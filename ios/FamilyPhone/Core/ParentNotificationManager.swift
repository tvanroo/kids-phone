import BackgroundTasks
import Foundation
import UserNotifications

@MainActor
public final class ParentNotificationManager: NSObject, UNUserNotificationCenterDelegate {
    public static let shared = ParentNotificationManager()

    nonisolated public static let schoolAlertCategoryId = "SCHOOL_ALERT"
    nonisolated public static let openLiveMapActionId = "OPEN_LIVE_MAP"
    nonisolated public static let dismissSchoolAlertActionId = "DISMISS_SCHOOL_ALERT"
    nonisolated public static let backgroundRefreshIdentifier = "app.familyphone.refresh"

    private weak var store: FamilyPhoneStore?
    private weak var childStore: ChildModeStore?
    private var didPrepareDelegate = false
    private var didRegisterBackgroundTask = false
    private var pendingLiveMapChild: String?
    private var pendingSelectedTab: Int?

    private override init() {
        super.init()
    }

    public func prepare() {
        guard !didPrepareDelegate else { return }
        didPrepareDelegate = true

        let center = UNUserNotificationCenter.current()
        center.delegate = self

        let openAction = UNNotificationAction(
            identifier: Self.openLiveMapActionId,
            title: "Open Live Map",
            options: [.foreground]
        )
        let dismissAction = UNNotificationAction(
            identifier: Self.dismissSchoolAlertActionId,
            title: "Dismiss",
            options: [.destructive]
        )
        let schoolCategory = UNNotificationCategory(
            identifier: Self.schoolAlertCategoryId,
            actions: [openAction, dismissAction],
            intentIdentifiers: [],
            options: [.customDismissAction]
        )
        center.setNotificationCategories([schoolCategory])
    }

    public func configure(store: FamilyPhoneStore, childStore: ChildModeStore? = nil) {
        prepare()
        self.store = store
        self.childStore = childStore
        store.onStateUpdated = { [weak self] state in
            self?.syncNotifications(for: state)
        }

        if let child = pendingLiveMapChild {
            pendingLiveMapChild = nil
            store.openLiveMap(for: child)
        } else if let tab = pendingSelectedTab {
            pendingSelectedTab = nil
            store.selectedTab = tab
        }

        if let currentState = store.state {
            syncNotifications(for: currentState)
        }
    }

    public func requestAuthorization() {
        let center = UNUserNotificationCenter.current()
        center.requestAuthorization(options: [.alert, .sound, .badge]) { _, _ in }
    }

    public func syncNotifications(for state: HouseholdState) {
        let center = UNUserNotificationCenter.current()

        // 1. School alert notifications
        let activeAlerts = state.activeSchoolAlerts
        let activeAlertIds = Set(activeAlerts.map(\.id))
        let previousAlertIds = KeychainStore.notifiedAlertIds()
        let newAlertIds = FamilyPhoneHelpers.diffNewIds(current: activeAlertIds, previous: previousAlertIds)

        for alert in activeAlerts where newAlertIds.contains(alert.id) {
            let content = UNMutableNotificationContent()
            content.title = FamilyPhoneHelpers.formatSchoolAlertTitle(alert)
            content.body = FamilyPhoneHelpers.formatSchoolAlertSubtitle(alert)
            content.sound = .default
            content.categoryIdentifier = Self.schoolAlertCategoryId
            content.userInfo = [
                "alertId": alert.id,
                "child": alert.child,
                "kind": "school_alert",
            ]
            content.threadIdentifier = "school_alert_\(alert.child)"

            let request = UNNotificationRequest(
                identifier: Self.schoolAlertNotificationId(alert.id),
                content: content,
                trigger: nil
            )
            center.add(request) { _ in }
        }

        KeychainStore.saveNotifiedAlertIds(previousAlertIds.union(activeAlertIds))

        // 2. Pending request notifications
        let pendingRequests = state.pendingRequests
        let currentRequestIds = Set(pendingRequests.map(\.id))
        let previousRequestIds = KeychainStore.notifiedRequestIds()
        let newRequestIds = FamilyPhoneHelpers.diffNewIds(current: currentRequestIds, previous: previousRequestIds)

        for item in pendingRequests where newRequestIds.contains(item.id) {
            let content = UNMutableNotificationContent()
            content.title = FamilyPhoneHelpers.formatRequestTitle(item, catalog: state.catalog)
            content.body = "Tap to review in Family Phone."
            content.sound = .default
            content.userInfo = [
                "requestId": item.id,
                "kind": "request",
            ]
            content.threadIdentifier = "requests"

            let request = UNNotificationRequest(
                identifier: Self.requestNotificationId(item.id),
                content: content,
                trigger: nil
            )
            center.add(request) { _ in }
        }

        KeychainStore.saveNotifiedRequestIds(currentRequestIds)

        // 3. Remove delivered notifications that are no longer active
        center.getDeliveredNotifications { delivered in
            var staleIds: [String] = []
            for notification in delivered {
                let info = notification.request.content.userInfo
                let kind = info["kind"] as? String
                if kind == "school_alert", let alertId = info["alertId"] as? String {
                    if !activeAlertIds.contains(alertId) {
                        staleIds.append(notification.request.identifier)
                    }
                } else if kind == "request", let reqId = info["requestId"] as? String {
                    if !currentRequestIds.contains(reqId) {
                        staleIds.append(notification.request.identifier)
                    }
                }
            }
            if !staleIds.isEmpty {
                let notificationCenter = UNUserNotificationCenter.current()
                notificationCenter.removeDeliveredNotifications(withIdentifiers: staleIds)
                notificationCenter.removePendingNotificationRequests(withIdentifiers: staleIds)
            }
        }

        // 4. Keep app badge accurate
        let badgeCount = activeAlerts.count + pendingRequests.count
        center.setBadgeCount(badgeCount) { _ in }
    }

    // MARK: - UNUserNotificationCenterDelegate

    nonisolated public func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        willPresent notification: UNNotification,
        withCompletionHandler completionHandler: @escaping (UNNotificationPresentationOptions) -> Void
    ) {
        completionHandler([.banner, .sound, .badge])
    }

    nonisolated public func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        didReceive response: UNNotificationResponse,
        withCompletionHandler completionHandler: @escaping () -> Void
    ) {
        let actionId = response.actionIdentifier
        let requestId = response.notification.request.identifier
        let info = response.notification.request.content.userInfo
        let kind = info["kind"] as? String ?? ""
        let alertId = info["alertId"] as? String ?? ""
        let child = info["child"] as? String ?? ""

        if kind == "school_alert", actionId == Self.dismissSchoolAlertActionId, !alertId.isEmpty {
            center.removeDeliveredNotifications(withIdentifiers: [requestId])
            center.removePendingNotificationRequests(withIdentifiers: [requestId])
            Task {
                var notified = KeychainStore.notifiedAlertIds()
                notified.insert(alertId)
                KeychainStore.saveNotifiedAlertIds(notified)
                _ = try? await FamilyPhoneAPI.shared.dismissSchoolAlert(alertId: alertId)
                await MainActor.run {
                    if let store = ParentNotificationManager.shared.store {
                        Task { await store.refresh(silent: true) }
                    }
                    completionHandler()
                }
            }
            return
        }

        Task { @MainActor in
            let manager = ParentNotificationManager.shared
            if kind == "school_alert" && (actionId == Self.openLiveMapActionId || actionId == UNNotificationDefaultActionIdentifier) {
                if !child.isEmpty {
                    if let store = manager.store {
                        store.openLiveMap(for: child)
                    } else {
                        manager.pendingLiveMapChild = child
                    }
                } else if let store = manager.store {
                    store.selectedTab = 1
                } else {
                    manager.pendingSelectedTab = 1
                }
            } else if kind == "request" && actionId == UNNotificationDefaultActionIdentifier {
                if let store = manager.store {
                    store.selectedTab = 2
                    Task { await store.refresh(silent: true) }
                } else {
                    manager.pendingSelectedTab = 2
                }
            }
            completionHandler()
        }
    }

    // MARK: - Background App Refresh

    public func registerBackgroundRefresh() {
        guard !didRegisterBackgroundTask else { return }
        guard Self.isBackgroundTaskIdentifierPermitted() else { return }
        didRegisterBackgroundTask = BGTaskScheduler.shared.register(
            forTaskWithIdentifier: Self.backgroundRefreshIdentifier,
            using: nil
        ) { task in
            guard let refreshTask = task as? BGAppRefreshTask else {
                task.setTaskCompleted(success: false)
                return
            }
            Task { @MainActor in
                ParentNotificationManager.shared.handleBackgroundRefresh(task: refreshTask)
            }
        }
    }

    public func scheduleBackgroundRefresh() {
        guard Self.isBackgroundTaskIdentifierPermitted() else { return }
        let request = BGAppRefreshTaskRequest(identifier: Self.backgroundRefreshIdentifier)
        request.earliestBeginDate = Date(timeIntervalSinceNow: 15 * 60)
        try? BGTaskScheduler.shared.submit(request)
    }

    private func handleBackgroundRefresh(task: BGAppRefreshTask) {
        scheduleBackgroundRefresh()

        let work = Task {
            if DeviceRoleStore.currentRole() == .child {
                if let cs = childStore, cs.deviceId != nil {
                    await cs.syncNow(silent: true)
                }
                task.setTaskCompleted(success: true)
                return
            }
            guard KeychainStore.sessionToken != nil else {
                task.setTaskCompleted(success: true)
                return
            }
            do {
                let state = try await FamilyPhoneAPI.shared.read()
                guard !Task.isCancelled else {
                    task.setTaskCompleted(success: false)
                    return
                }
                if !state.signedOut {
                    syncNotifications(for: state)
                }
                task.setTaskCompleted(success: true)
            } catch {
                task.setTaskCompleted(success: false)
            }
        }

        task.expirationHandler = {
            work.cancel()
            task.setTaskCompleted(success: false)
        }
    }

    private static func isBackgroundTaskIdentifierPermitted() -> Bool {
        guard let permitted = Bundle.main.object(forInfoDictionaryKey: "BGTaskSchedulerPermittedIdentifiers") as? [String] else {
            return false
        }
        return permitted.contains(backgroundRefreshIdentifier)
    }

    private static func schoolAlertNotificationId(_ id: String) -> String {
        "school_alert_\(id)"
    }

    private static func requestNotificationId(_ id: String) -> String {
        "request_\(id)"
    }
}
