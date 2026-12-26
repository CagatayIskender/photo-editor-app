import SwiftUI
import AurumCore

/// Picks the photo to edit. One tap opens it in the Studio.
struct PickerView: View {
    @ObservedObject var app: AppModel

    var body: some View {
        MediaPickerView(app: app, required: 1, accepts: .photos, title: String(localized: "Choose a photo")) { picked in
            if let photo = picked.first?.photo { app.openPhoto(photo) }
        } onCancel: {
            app.isPickerPresented = false
        }
    }
}
