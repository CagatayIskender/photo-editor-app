import AVFoundation
import CoreImage
import SwiftUI
import AurumCore

/// A photo as the camera wrote it: full resolution, no look, with its own
/// record of when and how it was taken.
public struct CapturedPhoto: Sendable {
    public let data: Data
    public let fileExtension: String
}

/// The in-app camera: a live preview with the chosen look applied, photos at
/// the most pixels the lens gives, and video with the look burned in.
///
/// Frames arrive on a capture queue, are graded with `FilterGraph` and
/// published as CGImages at preview size. Recording writes the graded frames
/// through `AVAssetWriter`, so what you see is what is recorded. A photo is
/// handed over untouched, because its look stays an edit.
@MainActor
public final class CameraController: NSObject, ObservableObject {
    public enum Position: Sendable { case back, front }
    public enum Mode: Sendable { case photo, video }
    public enum Flash: CaseIterable, Sendable { case off, auto, on }
    public enum State: Equatable { case idle, running, recording, denied, failed(String) }

    @Published public private(set) var preview: CGImage?
    /// What the camera saw shortly after it started or turned round, small and without a look.
    @Published public private(set) var plainFrame: CGImage?
    @Published public private(set) var state: State = .idle
    @Published public private(set) var position: Position = .back
    @Published public private(set) var mode: Mode = .photo
    @Published public private(set) var recordingSeconds: Double = 0
    @Published public private(set) var flash: Flash = .off
    @Published public private(set) var hasFlash = false
    /// The lenses on this side as magnifications of the main one, for example 0.5, 1 and 3.
    @Published public private(set) var lenses: [Double] = [1]
    @Published public private(set) var lens = 1.0
    /// How far the picture is magnified, in the same terms.
    @Published public private(set) var zoom = 1.0
    /// False when a video would be silent, because the microphone is not allowed.
    @Published public private(set) var hasSound = false
    /// The look applied live. Changing it takes effect on the next frame.
    @Published public var document: EditDocument

    private let hardware: CameraHardware
    private let processor: FrameProcessor
    private var maxZoom = 1.0
    private var photoContinuation: CheckedContinuation<CapturedPhoto, Error>?
    private let captured = PhotoBox()

    public init(catalog: LookCatalog) {
        self.document = EditDocument(source: SourceAsset(localIdentifier: "camera", pixelSize: PixelSize(width: 1080, height: 1920)))
        self.processor = FrameProcessor(graph: FilterGraph(catalog: catalog))
        self.hardware = CameraHardware(processor: processor)
        super.init()
        processor.onPreview = { [weak self] image in
            Task { @MainActor in self?.preview = image }
        }
        processor.onPlainFrame = { [weak self] image in
            Task { @MainActor in self?.plainFrame = image }
        }
        processor.onRecordingTime = { [weak self] seconds in
            Task { @MainActor in self?.recordingSeconds = seconds }
        }
    }

    // MARK: Session

    public func start() async {
        guard await AVCaptureDevice.requestAccess(for: .video) else { state = .denied; return }
        processor.setDocument(document)
        state = await change(position: position, mode: mode, lens: lens) ? .running : .failed("The camera couldn't start.")
        if state == .running { processor.requestPlainFrame() }
    }

    public func stop() {
        hardware.stop()
        state = .idle
    }

    public func flip() async {
        if await change(position: position == .back ? .front : .back, mode: mode, lens: 1) { processor.requestPlainFrame() }
    }

    /// Photo or video. The microphone is asked for here, the first time video is chosen.
    public func setMode(_ mode: Mode) async {
        guard mode != self.mode, state == .running else { return }
        if mode == .video { _ = await AVCaptureDevice.requestAccess(for: .audio) }
        await change(position: position, mode: mode, lens: lens)
    }

    public func setLens(_ lens: Double) async {
        guard state == .running else { return }
        guard lens != self.lens else { return setZoom(lens) }
        await change(position: position, mode: mode, lens: lens)
    }

    @discardableResult
    private func change(position: Position, mode: Mode, lens: Double) async -> Bool {
        guard let setup = await hardware.setUp(position: position, mode: mode, lens: lens) else { return false }
        self.position = position
        self.mode = mode
        lenses = setup.lenses
        self.lens = setup.lens
        zoom = setup.lens
        maxZoom = setup.maxZoom
        hasFlash = setup.hasFlash
        hasSound = setup.hasSound
        return true
    }

    public func documentDidChange() {
        processor.setDocument(document)
    }

    // MARK: Zoom, focus and flash

    /// Magnifies within the lens in use.
    public func setZoom(_ zoom: Double) {
        self.zoom = min(max(zoom, lens), max(maxZoom, lens))
        hardware.setZoom(self.zoom)
    }

    /// Focuses and exposes for a point of the preview, given from 0 to 1 from its top left.
    public func focus(at point: CGPoint) {
        hardware.focus(at: point)
    }

    /// Off, automatic, on. For video it is a steady light.
    public func cycleFlash() {
        flash = flash == .off ? .auto : (flash == .auto ? .on : .off)
        if state == .recording { hardware.setTorch(flash) }
    }

    // MARK: Photo

    /// Takes a photo at full resolution. The look is not applied to it.
    public func capturePhoto() async throws -> CapturedPhoto {
        guard photoContinuation == nil else { throw CameraError.notReady }
        return try await withCheckedThrowingContinuation { continuation in
            photoContinuation = continuation
            hardware.capturePhoto(flash: hasFlash ? flash : .off, delegate: self) { [weak self] in
                Task { @MainActor in self?.finishPhoto(error: CameraError.notReady) }
            }
        }
    }

    private func finishPhoto(error: Error?) {
        guard let continuation = photoContinuation else { return }
        photoContinuation = nil
        if let photo = captured.take() {
            continuation.resume(returning: photo)
        } else {
            continuation.resume(throwing: error ?? CameraError.noPhoto)
        }
    }

    // MARK: Video

    public func startRecording(to url: URL) {
        guard state == .running else { return }
        recordingSeconds = 0
        processor.startRecording(to: url)
        if hasFlash { hardware.setTorch(flash) }
        state = .recording
    }

    /// Finishes the movie file and returns its URL.
    @discardableResult
    public func stopRecording() async -> URL? {
        hardware.setTorch(.off)
        let url = await processor.stopRecording()
        state = .running
        recordingSeconds = 0
        return url
    }
}

/// Holds a photo between the camera's two calls, which come on its own queue.
private final class PhotoBox: @unchecked Sendable {
    private let lock = NSLock()
    private var photo: CapturedPhoto?

    func put(_ photo: CapturedPhoto) {
        lock.lock(); self.photo = photo; lock.unlock()
    }

    func take() -> CapturedPhoto? {
        lock.lock(); defer { photo = nil; lock.unlock() }
        return photo
    }
}

enum CameraError: Error {
    /// The session is not running, for example just after a phone call.
    case notReady
    case noPhoto
}

extension CameraController: AVCapturePhotoCaptureDelegate {
    nonisolated public func photoOutput(_ output: AVCapturePhotoOutput, didFinishProcessingPhoto photo: AVCapturePhoto, error: Error?) {
        guard error == nil, let data = photo.fileDataRepresentation() else { return }
        captured.put(CapturedPhoto(data: data, fileExtension: CameraHardware.isJPEG(data) ? "jpg" : "heic"))
    }

    /// Always the last call for a photo, whether it worked or not.
    nonisolated public func photoOutput(_ output: AVCapturePhotoOutput, didFinishCaptureFor resolvedSettings: AVCaptureResolvedPhotoSettings, error: Error?) {
        Task { @MainActor in self.finishPhoto(error: error) }
    }
}
