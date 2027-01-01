import SwiftUI

@main
struct FamilyPhoneApp: App {
    @StateObject private var store = FamilyPhoneStore()
    @StateObject private var childStore = ChildModeStore()

    init() {
        ParentNotificationManager.shared.prepare()
        ParentNotificationManager.shared.registerBackgroundRefresh()
    }

    var body: some Scene {
        WindowGroup {
            ContentView(store: store, childStore: childStore)
                .onAppear {
                    ParentNotificationManager.shared.configure(store: store, childStore: childStore)
                    if DeviceRoleStore.currentRole() == .parent && store.signedIn {
                        ParentNotificationManager.shared.requestAuthorization()
                    }
                }
        }
    }
}
