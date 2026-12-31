import SwiftUI

@main
struct FamilyPhoneApp: App {
    @StateObject private var store = FamilyPhoneStore()

    init() {
        ParentNotificationManager.shared.prepare()
        ParentNotificationManager.shared.registerBackgroundRefresh()
    }

    var body: some Scene {
        WindowGroup {
            ContentView(store: store)
                .onAppear {
                    ParentNotificationManager.shared.configure(store: store)
                    if store.signedIn {
                        ParentNotificationManager.shared.requestAuthorization()
                    }
                }
        }
    }
}
