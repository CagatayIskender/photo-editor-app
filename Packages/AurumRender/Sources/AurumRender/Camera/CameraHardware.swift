import AVFoundation
import AurumCore

/// The capture session and the lenses behind it. Everything here runs on the
/// capture queue, so a slow change of lens never holds up the screen.
final class CameraHardware: @unchecked Sendable {
    /// What the camera can do once it is set up.
    struct Setup: Sendable {
        let lenses: [Double]
        let lens: Double
        let maxZoom: Double
        let hasFlash: Bool
        let hasSound: Bool
    }

    private struct Lens {
        let device: AVCaptureDevice
        /// Magnification next to the main lens.
        let factor: Double
    }

    private let session = AVCaptureSession()
    private let videoOutput = AVCaptureVideoDataOutput()
    private let audioOutput = AVCaptureAudioDataOutput()
    private let photoOutput = AVCapturePhotoOutput()
    private let queue = DispatchQueue(label: "aurum.camera")
    private let processor: FrameProcessor
    private var lens: Lens?
    private var refocus: NSObjectProtocol?

    /// Past this a phone's picture is mostly guesswork.
    private static let maxMagnification = 8.0

    init(processor: FrameProcessor) {
        self.processor = processor
    }

    deinit {
        if let refocus { NotificationCenter.default.removeObserver(refocus) }
    }

    // MARK: Session

    /// Sets the session up and starts it. Nil when the camera can't be used;
    /// a session that was already running then goes on as it was.
    func setUp(position: CameraController.Position, mode: CameraController.Mode, lens: Double) async -> Setup? {
        await withCheckedContinuation { continuation in
            queue.async {
                let setup = self.configure(position: position, mode: mode, factor: lens)
                if setup != nil, !self.session.isRunning { self.session.startRunning() }
                continuation.resume(returning: setup)
            }
        }
    }

    func stop() {
        queue.async { self.session.stopRunning() }
    }

    private func configure(position: CameraController.Position, mode: CameraController.Mode, factor: Double) -> Setup? {
        let lenses = Self.lenses(at: position)
        guard let lens = lenses.first(where: { $0.factor == factor }) ?? lenses.first(where: { $0.factor == 1 }),
              let input = try? AVCaptureDeviceInput(device: lens.device) else { return nil }

        session.beginConfiguration()
        let previous = session.inputs, previousPreset = session.sessionPreset
        previous.forEach(session.removeInput)
        // Only the photo preset gives the sensor's full resolution.
        session.sessionPreset = mode == .photo ? .photo : .high
        guard session.canAddInput(input) else {
            session.sessionPreset = previousPreset
            for old in previous where session.canAddInput(old) { session.addInput(old) }
            session.commitConfiguration()
            return nil
        }
        session.addInput(input)
        var hasSound = false
        // Never asked for here: `CameraController` does, when video is chosen.
        if mode == .video, AVCaptureDevice.authorizationStatus(for: .audio) == .authorized,
           let microphone = AVCaptureDevice.default(for: .audio), let sound = try? AVCaptureDeviceInput(device: microphone), session.canAddInput(sound) {
            session.addInput(sound)
            hasSound = true
        }
        addOutputs()
        if let connection = videoOutput.connection(with: .video) {
            if connection.isVideoOrientationSupported { connection.videoOrientation = .portrait }
            if connection.isVideoMirroringSupported {
                connection.automaticallyAdjustsVideoMirroring = false
                connection.isVideoMirrored = position == .front
            }
        }
        askForFullResolution(from: lens.device)
        session.commitConfiguration()
        // Once more, in case the new format only took effect just now.
        askForFullResolution(from: lens.device)

        self.lens = lens
        processor.setHasSound(hasSound)
        followSubject(of: lens.device)
        onDevice { $0.videoZoomFactor = 1 }
        return Setup(
            lenses: lenses.map(\.factor), lens: lens.factor, maxZoom: lens.factor * Self.maxZoomFactor(of: lens.device),
            hasFlash: mode == .photo ? photoOutput.supportedFlashModes.contains(.on) : lens.device.hasTorch,
            hasSound: hasSound
        )
    }

    private func addOutputs() {
        if !session.outputs.contains(videoOutput), session.canAddOutput(videoOutput) {
            videoOutput.videoSettings = [kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_32BGRA]
            videoOutput.alwaysDiscardsLateVideoFrames = true
            videoOutput.setSampleBufferDelegate(processor, queue: queue)
            session.addOutput(videoOutput)
        }
        if !session.outputs.contains(audioOutput), session.canAddOutput(audioOutput) {
            audioOutput.setSampleBufferDelegate(processor, queue: queue)
            session.addOutput(audioOutput)
        }
        if !session.outputs.contains(photoOutput), session.canAddOutput(photoOutput) {
            session.addOutput(photoOutput)
            photoOutput.maxPhotoQualityPrioritization = .quality
        }
    }

    /// Left alone, a photo output settles for the smallest size the lens offers.
    private func askForFullResolution(from device: AVCaptureDevice) {
        let sizes = device.activeFormat.supportedMaxPhotoDimensions
        guard session.outputs.contains(photoOutput),
              let largest = sizes.max(by: { Int($0.width) * Int($0.height) < Int($1.width) * Int($1.height) }) else { return }
        // Setting it holds up the camera, even when nothing changes.
        let current = photoOutput.maxPhotoDimensions
        if current.width != largest.width || current.height != largest.height { photoOutput.maxPhotoDimensions = largest }
    }

    // MARK: Lenses

    /// The lenses on one side, widest first. Each is used by itself, because
    /// the combined "triple camera" gives no more than 12 megapixels.
    private static func lenses(at position: CameraController.Position) -> [Lens] {
        let side: AVCaptureDevice.Position = position == .back ? .back : .front
        guard let main = AVCaptureDevice.default(.builtInWideAngleCamera, for: .video, position: side) else { return [] }
        let combined = [AVCaptureDevice.DeviceType.builtInTripleCamera, .builtInDualWideCamera, .builtInDualCamera].lazy
            .compactMap { AVCaptureDevice.default($0, for: .video, position: side) }.first
        guard let combined else { return [Lens(device: main, factor: 1)] }
        // Magnifications next to the widest lens: 1 for itself, then where each next one takes over.
        let steps = [1] + combined.virtualDeviceSwitchOverVideoZoomFactors.map(\.doubleValue)
        let devices = combined.constituentDevices
        guard steps.count == devices.count, let mainIndex = devices.firstIndex(where: { $0.deviceType == .builtInWideAngleCamera }) else {
            return [Lens(device: main, factor: 1)]
        }
        return zip(devices, steps).map { Lens(device: $0, factor: $1 / steps[mainIndex]) }
    }

    private static func maxZoomFactor(of device: AVCaptureDevice) -> Double {
        min(Double(device.maxAvailableVideoZoomFactor), maxMagnification)
    }

    func setZoom(_ zoom: Double) {
        queue.async {
            guard let lens = self.lens else { return }
            self.onDevice { $0.videoZoomFactor = CGFloat(min(max(zoom / lens.factor, 1), Self.maxZoomFactor(of: $0))) }
        }
    }

    // MARK: Focus and light

    func focus(at point: CGPoint) {
        queue.async {
            // The frames are upright and perhaps mirrored, the sensor is neither. The output knows how they relate.
            let whole = self.videoOutput.outputRectConverted(fromMetadataOutputRect: CGRect(x: 0, y: 0, width: 1, height: 1))
            guard whole.width > 0, whole.height > 0 else { return }
            let side = 0.02
            let spot = CGRect(
                x: whole.minX + (point.x - side / 2) * whole.width, y: whole.minY + (point.y - side / 2) * whole.height,
                width: side * whole.width, height: side * whole.height
            )
            let onSensor = self.videoOutput.metadataOutputRectConverted(fromOutputRect: spot)
            self.aim(at: CGPoint(x: min(max(onSensor.midX, 0), 1), y: min(max(onSensor.midY, 0), 1)), isChosen: true)
        }
    }

    /// Focus stays where it was tapped until the scene changes, then goes back to the middle.
    private func followSubject(of device: AVCaptureDevice) {
        if let refocus { NotificationCenter.default.removeObserver(refocus) }
        refocus = NotificationCenter.default.addObserver(forName: .AVCaptureDeviceSubjectAreaDidChange, object: device, queue: nil) { [weak self] _ in
            guard let self else { return }
            self.queue.async { self.aim(at: CGPoint(x: 0.5, y: 0.5), isChosen: false) }
        }
        aim(at: CGPoint(x: 0.5, y: 0.5), isChosen: false)
    }

    private func aim(at point: CGPoint, isChosen: Bool) {
        onDevice { device in
            let focus: AVCaptureDevice.FocusMode = isChosen ? .autoFocus : .continuousAutoFocus
            if device.isFocusPointOfInterestSupported, device.isFocusModeSupported(focus) {
                device.focusPointOfInterest = point
                device.focusMode = focus
            }
            if device.isExposurePointOfInterestSupported, device.isExposureModeSupported(.continuousAutoExposure) {
                device.exposurePointOfInterest = point
                device.exposureMode = .continuousAutoExposure
            }
            device.isSubjectAreaChangeMonitoringEnabled = isChosen
        }
    }

    func setTorch(_ flash: CameraController.Flash) {
        queue.async {
            self.onDevice { device in
                let mode: AVCaptureDevice.TorchMode = flash == .off ? .off : (flash == .auto ? .auto : .on)
                if device.hasTorch, device.isTorchModeSupported(mode) { device.torchMode = mode }
            }
        }
    }

    private func onDevice(_ change: (AVCaptureDevice) -> Void) {
        guard let device = lens?.device, (try? device.lockForConfiguration()) != nil else { return }
        change(device)
        device.unlockForConfiguration()
    }

    // MARK: Photo

    /// `onRefused` is called instead of the delegate when the camera isn't
    /// running. Asking for a photo then would end the app.
    func capturePhoto(flash: CameraController.Flash, delegate: AVCapturePhotoCaptureDelegate, onRefused: @escaping @Sendable () -> Void) {
        queue.async {
            guard self.session.isRunning, let connection = self.photoOutput.connection(with: .video),
                  connection.isActive, connection.isEnabled else { return onRefused() }
            if connection.isVideoOrientationSupported { connection.videoOrientation = .portrait }
            let settings = self.photoOutput.availablePhotoCodecTypes.contains(.hevc)
                ? AVCapturePhotoSettings(format: [AVVideoCodecKey: AVVideoCodecType.hevc])
                : AVCapturePhotoSettings()
            let size = self.photoOutput.maxPhotoDimensions
            if size.width > 0 { settings.maxPhotoDimensions = size }
            settings.photoQualityPrioritization = .quality
            let mode: AVCaptureDevice.FlashMode = flash == .off ? .off : (flash == .auto ? .auto : .on)
            if self.photoOutput.supportedFlashModes.contains(mode) { settings.flashMode = mode }
            self.photoOutput.capturePhoto(with: settings, delegate: delegate)
        }
    }

    static func isJPEG(_ data: Data) -> Bool { data.starts(with: [0xFF, 0xD8]) }
}
