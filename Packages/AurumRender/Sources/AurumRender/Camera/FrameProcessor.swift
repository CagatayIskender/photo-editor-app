import AVFoundation
import CoreImage
import AurumCore

/// Grades camera frames off the main thread and feeds the recorder.
final class FrameProcessor: NSObject, AVCaptureVideoDataOutputSampleBufferDelegate, AVCaptureAudioDataOutputSampleBufferDelegate, @unchecked Sendable {
    private let lock = NSLock()
    private var graph: FilterGraph
    private var document: EditDocument?
    private let context = CIContext(options: [.cacheIntermediates: false])
    var onPreview: ((CGImage) -> Void)?
    /// A small frame without a look, sent once each time one is asked for.
    var onPlainFrame: ((CGImage) -> Void)?
    /// Frames left until the plain one is taken; nil when none is asked for.
    private var framesToPlain: Int?
    var onRecordingTime: ((Double) -> Void)?

    /// Whether a microphone is feeding the session. Without one a movie gets no sound track to wait for.
    private var hasSound = false

    // Recording state, touched only on the capture queue except where locked.
    private var writer: AVAssetWriter?
    private var videoInput: AVAssetWriterInput?
    private var audioInput: AVAssetWriterInput?
    private var adaptor: AVAssetWriterInputPixelBufferAdaptor?
    private var startTime: CMTime?
    private var pendingURL: URL?
    private var stopContinuation: CheckedContinuation<URL?, Never>?

    /// Longest side of preview frames.
    static let previewSize: CGFloat = 1280
    /// Longest side of a plain frame, enough for the look strip.
    static let plainSize: CGFloat = 320
    /// The first frames are dark while the camera finds its exposure.
    static let framesToSettle = 20

    init(graph: FilterGraph) {
        self.graph = graph
    }

    func setDocument(_ document: EditDocument) {
        lock.lock(); self.document = document; lock.unlock()
    }

    /// Asks for a frame without a look, once the camera has settled.
    func requestPlainFrame() {
        lock.lock(); framesToPlain = Self.framesToSettle; lock.unlock()
    }

    private func isPlainFrameDue() -> Bool {
        lock.lock(); defer { lock.unlock() }
        guard let left = framesToPlain else { return false }
        framesToPlain = left > 1 ? left - 1 : nil
        return left <= 1
    }

    func setHasSound(_ hasSound: Bool) {
        lock.lock(); self.hasSound = hasSound; lock.unlock()
    }

    func graded(_ image: CIImage, document: EditDocument) -> CIImage {
        var doc = document
        doc.crop = .identity
        return graph.apply(doc, to: image)
    }

    func captureOutput(_ output: AVCaptureOutput, didOutput sampleBuffer: CMSampleBuffer, from connection: AVCaptureConnection) {
        if output is AVCaptureAudioDataOutput {
            appendAudio(sampleBuffer)
            return
        }
        guard let pixelBuffer = CMSampleBufferGetImageBuffer(sampleBuffer) else { return }
        lock.lock(); let doc = document; lock.unlock()
        let frame = CIImage(cvPixelBuffer: pixelBuffer)
        let output = doc.map { graded(frame, document: $0) } ?? frame
        let time = CMSampleBufferGetPresentationTimeStamp(sampleBuffer)
        appendVideo(output, at: time, size: frame.extent.size)

        if let cg = picture(of: output, maxPixelSize: Self.previewSize) { onPreview?(cg) }
        if isPlainFrameDue(), let cg = picture(of: frame, maxPixelSize: Self.plainSize) { onPlainFrame?(cg) }
    }

    private func picture(of image: CIImage, maxPixelSize: CGFloat) -> CGImage? {
        let scale = min(1, maxPixelSize / max(image.extent.width, image.extent.height))
        let small = image.transformed(by: CGAffineTransform(scaleX: scale, y: scale))
        return context.createCGImage(small, from: small.extent)
    }

    // MARK: Recording

    func startRecording(to url: URL) {
        lock.lock(); pendingURL = url; lock.unlock()
    }

    func stopRecording() async -> URL? {
        await withCheckedContinuation { continuation in
            lock.lock()
            guard let writer, let videoInput else {
                pendingURL = nil
                lock.unlock()
                continuation.resume(returning: nil)
                return
            }
            stopContinuation = continuation
            // Taken away at once, so no frame is added to a movie being finished.
            let audioInput = self.audioInput
            self.writer = nil
            self.videoInput = nil
            self.audioInput = nil
            adaptor = nil
            startTime = nil
            lock.unlock()
            videoInput.markAsFinished()
            audioInput?.markAsFinished()
            let url = writer.outputURL
            writer.finishWriting { [weak self] in
                guard let self else { return }
                self.lock.lock()
                let c = self.stopContinuation
                self.stopContinuation = nil
                self.lock.unlock()
                c?.resume(returning: writer.status == .completed ? url : nil)
            }
        }
    }

    private func appendVideo(_ image: CIImage, at time: CMTime, size: CGSize) {
        lock.lock()
        if writer == nil, let url = pendingURL {
            pendingURL = nil
            setUpWriter(url: url, size: size, at: time)
        }
        let input = videoInput, adaptor = self.adaptor, start = startTime
        lock.unlock()
        guard let input, let adaptor, let start, input.isReadyForMoreMediaData,
              let pool = adaptor.pixelBufferPool else { return }
        var buffer: CVPixelBuffer?
        CVPixelBufferPoolCreatePixelBuffer(nil, pool, &buffer)
        guard let buffer else { return }
        context.render(image, to: buffer)
        adaptor.append(buffer, withPresentationTime: time)
        onRecordingTime?(CMTimeSubtract(time, start).seconds)
    }

    private func appendAudio(_ sample: CMSampleBuffer) {
        lock.lock(); let input = audioInput, started = startTime != nil; lock.unlock()
        guard started, let input, input.isReadyForMoreMediaData else { return }
        input.append(sample)
    }

    /// Called with the lock held.
    private func setUpWriter(url: URL, size: CGSize, at time: CMTime) {
        try? FileManager.default.removeItem(at: url)
        guard let writer = try? AVAssetWriter(outputURL: url, fileType: .mov) else { return }
        let video = AVAssetWriterInput(mediaType: .video, outputSettings: [
            AVVideoCodecKey: AVVideoCodecType.hevc,
            AVVideoWidthKey: size.width,
            AVVideoHeightKey: size.height
        ])
        video.expectsMediaDataInRealTime = true
        var audio: AVAssetWriterInput?
        if hasSound {
            let input = AVAssetWriterInput(mediaType: .audio, outputSettings: [
                AVFormatIDKey: kAudioFormatMPEG4AAC,
                AVNumberOfChannelsKey: 1,
                AVSampleRateKey: 44_100,
                AVEncoderBitRateKey: 128_000
            ])
            input.expectsMediaDataInRealTime = true
            audio = input
        }
        let adaptor = AVAssetWriterInputPixelBufferAdaptor(assetWriterInput: video, sourcePixelBufferAttributes: [
            kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_32BGRA,
            kCVPixelBufferWidthKey as String: size.width,
            kCVPixelBufferHeightKey as String: size.height
        ])
        if writer.canAdd(video) { writer.add(video) }
        if let audio, writer.canAdd(audio) { writer.add(audio) }
        // Written out as it goes, so what was recorded plays even if the app is closed in the middle.
        writer.movieFragmentInterval = CMTime(seconds: 2, preferredTimescale: 600)
        writer.startWriting()
        writer.startSession(atSourceTime: time)
        self.writer = writer
        self.videoInput = video
        self.audioInput = audio
        self.adaptor = adaptor
        self.startTime = time
    }
}
