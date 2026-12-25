/// Lets one background render through at a time, and none while paused.
actor RenderGate {
    private var isPaused = false
    private var isBusy = false
    private var waiting: [CheckedContinuation<Void, Never>] = []

    func setPaused(_ paused: Bool) {
        isPaused = paused
        if !paused { wake() }
    }

    /// Waits for a turn. Returns false, holding nothing, when the task was
    /// cancelled meanwhile; otherwise the caller must `leave()` when done.
    func enter() async -> Bool {
        while isPaused || isBusy {
            await withCheckedContinuation { waiting.append($0) }
        }
        guard !Task.isCancelled else {
            wake()
            return false
        }
        isBusy = true
        return true
    }

    func leave() {
        isBusy = false
        wake()
    }

    private func wake() {
        let ready = waiting
        waiting = []
        ready.forEach { $0.resume() }
    }
}
