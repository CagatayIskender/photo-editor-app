import SwiftUI
import AurumCore
import AurumDesign
import AurumServices

/// A photo or video the user picked.
public struct PickedMedia: Identifiable, Hashable, Sendable {
    public enum Kind: Hashable, Sendable { case photo, video }

    public let id: String
    public let kind: Kind
    public let pixelSize: PixelSize
    /// Video length in seconds; 0 for photos.
    public let duration: Double
    public let creationDate: Date?

    public init(id: String, kind: Kind, pixelSize: PixelSize, duration: Double = 0, creationDate: Date? = nil) {
        self.id = id
        self.kind = kind
        self.pixelSize = pixelSize
        self.duration = duration
        self.creationDate = creationDate
    }

    init(_ item: LibraryItem) {
        switch item {
        case .photo(let photo):
            self.init(id: photo.id, kind: .photo, pixelSize: photo.pixelSize, creationDate: photo.creationDate)
        case .video(let video):
            self.init(id: video.id, kind: .video, pixelSize: video.pixelSize, duration: video.duration, creationDate: video.creationDate)
        }
    }

    public var source: SourceAsset { SourceAsset(localIdentifier: id, pixelSize: pixelSize) }

    /// The item as a photo to edit or print.
    var photo: LibraryPhoto { LibraryPhoto(id: id, pixelSize: pixelSize, creationDate: creationDate) }

    /// The clip this item becomes on a plain timeline.
    public var clip: Clip {
        switch kind {
        case .photo: return Clip.photo(source)
        case .video: return Clip(kind: .video, source: source, sourceDuration: duration)
        }
    }

    /// The item as template media.
    public var templateMedia: TemplateMedia {
        TemplateMedia(source: source, kind: kind == .video ? .video : .photo, duration: duration)
    }
}

/// Picks photos, or photos and videos, from the whole library with Apple's
/// picker. The order of picking is the order they are handed over in.
struct MediaPickerView: View {
    enum Accepts { case photos, photosAndVideos }

    @ObservedObject var app: AppModel
    /// The most that can be picked, or nil for any number.
    let required: Int?
    let accepts: Accepts
    let title: String
    let onDone: ([PickedMedia]) -> Void
    let onCancel: () -> Void
    /// True when pushed inside another navigation stack, such as Templates.
    let embedded: Bool

    @Environment(\.dismiss) private var dismiss

    init(app: AppModel, required: Int?, accepts: Accepts = .photosAndVideos, title: String, embedded: Bool = false, onDone: @escaping ([PickedMedia]) -> Void, onCancel: @escaping () -> Void = {}) {
        self.app = app
        self.required = required
        self.accepts = accepts
        self.title = title
        self.embedded = embedded
        self.onDone = onDone
        self.onCancel = onCancel
    }

    var body: some View {
        Group {
            if let library = app.deps.photos as? LivePhotoLibrary {
                LibraryPicker(library: library, files: app.deps.files, limit: required, accepts: accepts, onDone: onDone, onCancel: cancel)
                    // Apple's picker brings its own bar, with a way back.
                    .toolbar(.hidden, for: .navigationBar)
            } else if embedded {
                sampleGrid
            } else {
                NavigationStack {
                    sampleGrid.toolbar {
                        ToolbarItem(placement: .cancellationAction) {
                            Button("Cancel", action: cancel).foregroundColor(AurumColor.textSecondary)
                        }
                    }
                }
            }
        }
        .preferredColorScheme(.dark)
    }

    private var sampleGrid: some View {
        SampleMediaGrid(photos: app.deps.photos, limit: required, onDone: onDone)
            .navigationTitle(title)
            .navigationBarTitleDisplayMode(.inline)
    }

    private func cancel() {
        if embedded { dismiss() }
        onCancel()
    }

    /// A plain timeline of the picked items, in picking order.
    nonisolated static func project(from picked: [PickedMedia]) -> VideoProject {
        var project = VideoProject()
        for item in picked { project.append(item.clip) }
        // Match the first item's shape so a landscape clip isn't cropped to a story.
        if let first = picked.first, first.pixelSize.aspectRatio > 1.2 { project.aspect = .landscape }
        return project
    }
}

/// The generated photos of previews and UI tests, which are in no library
/// Apple's picker could show. With a limit of one, a tap picks.
private struct SampleMediaGrid: View {
    let photos: PhotoLibraryService
    let limit: Int?
    let onDone: ([PickedMedia]) -> Void
    @State private var items: [PickedMedia] = []
    @State private var picked: [PickedMedia] = []

    var body: some View {
        ScrollView {
            LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 2), count: 3), spacing: 2) {
                ForEach(Array(items.enumerated()), id: \.element.id) { index, item in
                    SampleMediaCell(item: item, photos: photos, isPicked: picked.contains(item)) { pick(item) }
                        .accessibilityLabel(String(localized: "Photo \(index + 1)"))
                        .accessibilityIdentifier("picker.cell.\(index)")
                }
            }
        }
        .background(AurumColor.background.ignoresSafeArea())
        .toolbar {
            if limit != 1 {
                ToolbarItem(placement: .confirmationAction) {
                    Button("Continue") { onDone(picked) }
                        .disabled(picked.isEmpty)
                        .accessibilityIdentifier("mediaPicker.continue")
                }
            }
        }
        .task {
            items = await photos.recentPhotos(limit: 60).map { PickedMedia(.photo($0)) }
        }
    }

    private func pick(_ item: PickedMedia) {
        if limit == 1 { return onDone([item]) }
        if let i = picked.firstIndex(of: item) {
            picked.remove(at: i)
        } else if limit.map({ picked.count < $0 }) ?? true {
            picked.append(item)
        }
    }
}

private struct SampleMediaCell: View {
    let item: PickedMedia
    let photos: PhotoLibraryService
    let isPicked: Bool
    let onSelect: () -> Void
    @State private var image: UIImage?

    var body: some View {
        Button(action: onSelect) {
            AurumColor.surface
                .aspectRatio(1, contentMode: .fill)
                .overlay {
                    if let image { Image(uiImage: image).resizable().scaledToFill() }
                }
                .clipped()
                .overlay {
                    if isPicked { Rectangle().stroke(AurumColor.accent, lineWidth: 3) }
                }
                .contentShape(Rectangle())
        }
        .buttonStyle(.pressable)
        .accessibilityAddTraits(isPicked ? [.isButton, .isSelected] : .isButton)
        .task(id: item.id) { image = await photos.thumbnail(for: item.id, side: 240) }
    }
}
