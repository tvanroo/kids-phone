import SwiftUI

public struct ContentView: View {
    @ObservedObject var store: FamilyPhoneStore
    @ObservedObject var childStore: ChildModeStore
    @Environment(\.scenePhase) private var scenePhase
    @State private var role: DeviceRole? = DeviceRoleStore.currentRole()

    public init(store: FamilyPhoneStore, childStore: ChildModeStore) {
        self.store = store
        self.childStore = childStore
    }

    private var pendingBadgeCount: Int {
        store.state?.pendingRequests.count ?? 0
    }

    public var body: some View {
        Group {
            switch role {
            case nil:
                RoleSelectionView(
                    onSelectParent: {
                        DeviceRoleStore.setRole(.parent)
                        role = .parent
                    },
                    onSelectChild: {
                        DeviceRoleStore.setRole(.child)
                        role = .child
                    }
                )
            case .child:
                if childStore.confirmed {
                    ChildHomeView(childStore: childStore)
                } else {
                    ChildPairingView(childStore: childStore) {
                        DeviceRoleStore.setRole(nil)
                        role = nil
                    }
                }
            case .parent:
                parentRootView
            }
        }
        .onAppear {
            childStore.onRoleCleared = {
                role = nil
            }
            if role == .parent && store.signedIn {
                store.startPolling()
                Task { await store.refresh(silent: true) }
            } else if role == .child && childStore.deviceId != nil {
                childStore.startPolling()
                Task { await childStore.syncNow(silent: true) }
            }
        }
        .onChange(of: role) { _, newRole in
            if newRole == .parent {
                childStore.stopPolling()
                if store.signedIn {
                    ParentNotificationManager.shared.requestAuthorization()
                    store.startPolling()
                    Task { await store.refresh(silent: true) }
                }
            } else if newRole == .child {
                store.stopPolling()
                if childStore.deviceId != nil {
                    childStore.startPolling()
                    Task { await childStore.syncNow(silent: true) }
                }
            } else {
                store.stopPolling()
                childStore.stopPolling()
            }
        }
        .onChange(of: store.signedIn) { _, isSignedIn in
            guard role == .parent else { return }
            if isSignedIn {
                ParentNotificationManager.shared.requestAuthorization()
                store.startPolling()
                Task { await store.refresh(silent: true) }
            } else {
                store.stopPolling()
            }
        }
        .onChange(of: scenePhase) { _, newPhase in
            switch newPhase {
            case .active:
                if role == .parent && store.signedIn {
                    store.startPolling()
                    Task { await store.refresh(silent: true) }
                } else if role == .child && childStore.deviceId != nil {
                    childStore.startPolling()
                    Task { await childStore.syncNow(silent: true) }
                }
            case .background:
                store.stopPolling()
                childStore.stopPolling()
                ParentNotificationManager.shared.scheduleBackgroundRefresh()
            default:
                break
            }
        }
    }

    private var parentRootView: some View {
        ZStack(alignment: .top) {
            if !store.signedIn {
                AuthView(store: store, onSwitchToChildMode: {
                    DeviceRoleStore.setRole(.child)
                    role = .child
                })
            } else {
                TabView(selection: $store.selectedTab) {
                    KidsTabView(store: store)
                        .tabItem {
                            Label("Kids", systemImage: "shield.fill")
                        }
                        .tag(0)

                    FamilyMapView(store: store)
                        .tabItem {
                            Label("Map", systemImage: "map.fill")
                        }
                        .tag(1)

                    RequestsTabView(store: store)
                        .tabItem {
                            Label("Requests", systemImage: "tray.fill")
                        }
                        .badge(pendingBadgeCount)
                        .tag(2)

                    SettingsTabView(store: store)
                        .tabItem {
                            Label("Settings", systemImage: "gearshape.fill")
                        }
                        .tag(3)
                }
                .tint(FamilyTheme.primary)
            }

            if store.signedIn, let message = store.banner, !message.isEmpty {
                bannerOverlay(message)
                    .transition(.move(edge: .top).combined(with: .opacity))
                    .zIndex(10)
            }
        }
        .animation(.easeInOut(duration: 0.2), value: store.banner)
    }

    private func bannerOverlay(_ message: String) -> some View {
        HStack(spacing: 10) {
            Text(message)
                .font(.subheadline.weight(.medium))
                .foregroundColor(FamilyTheme.bannerFg)
                .lineLimit(3)
                .frame(maxWidth: .infinity, alignment: .leading)

            Button {
                store.banner = nil
            } label: {
                Image(systemName: "xmark")
                    .font(.caption.weight(.bold))
                    .foregroundColor(FamilyTheme.bannerFg.opacity(0.9))
                    .padding(6)
            }
            .accessibilityLabel("Dismiss message")
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 11)
        .background(FamilyTheme.bannerBg.opacity(0.96))
        .overlay(
            RoundedRectangle(cornerRadius: 14, style: .continuous)
                .stroke(FamilyTheme.border, lineWidth: 1)
        )
        .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
        .shadow(color: .black.opacity(0.18), radius: 10, y: 4)
        .padding(.horizontal, 16)
        .padding(.top, 8)
    }
}
