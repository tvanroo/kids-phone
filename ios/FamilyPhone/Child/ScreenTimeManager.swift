import Foundation
import SwiftUI

#if canImport(FamilyControls)
import FamilyControls
#endif
#if canImport(DeviceActivity)
import DeviceActivity
#endif

@MainActor
public final class ScreenTimeManager: ObservableObject {
    @Published public private(set) var authStatus: String = "notDetermined"
    @Published public private(set) var authMode: String = "none"
    @Published public var lastError: String?
    @Published public private(set) var isAuthorizing: Bool = false

    private let authModeKey = "child_screentime_auth_mode"

    public init() {
        authMode = UserDefaults.standard.string(forKey: authModeKey) ?? "none"
        refreshStatus()
    }

    public var isAuthorized: Bool {
        authStatus == "approved"
    }

    public func refreshStatus() {
        #if canImport(FamilyControls)
        switch AuthorizationCenter.shared.authorizationStatus {
        case .approved:
            authStatus = "approved"
            if authMode == "none" { authMode = "child" }
        case .denied:
            authStatus = "denied"
        case .notDetermined:
            authStatus = "notDetermined"
        @unknown default:
            authStatus = "notDetermined"
        }
        #else
        authStatus = "unsupported"
        #endif
    }

    public func requestAuthorization(forChild: Bool) async -> Bool {
        #if canImport(FamilyControls)
        isAuthorizing = true
        lastError = nil
        defer { isAuthorizing = false }
        do {
            try await AuthorizationCenter.shared.requestAuthorization(for: forChild ? .child : .individual)
            authMode = forChild ? "child" : "individual"
            UserDefaults.standard.set(authMode, forKey: authModeKey)
            refreshStatus()
            return authStatus == "approved"
        } catch {
            refreshStatus()
            lastError = "Screen Time could not be authorized on this device: \(error.localizedDescription)"
            return false
        }
        #else
        authStatus = "unsupported"
        lastError = "Screen Time frameworks are not available on this platform."
        return false
        #endif
    }

    #if canImport(FamilyControls)
    public func selection(
        for policyId: String,
        snapshot: ChildEnforcementSnapshot? = SharedChildStore.loadSnapshot()
    ) -> (selection: FamilyActivitySelection, mode: PolicySelectionMode) {
        if let rec = snapshot?.selectionsByPolicy[policyId],
           let decoded = try? JSONDecoder().decode(FamilyActivitySelection.self, from: rec.selectionData) {
            return (decoded, rec.mode)
        }
        return (FamilyActivitySelection(), .blockSelected)
    }

    public func saveSelection(
        _ selection: FamilyActivitySelection,
        mode: PolicySelectionMode,
        for policyId: String,
        snapshot: inout ChildEnforcementSnapshot
    ) {
        if let data = try? JSONEncoder().encode(selection) {
            snapshot.selectionsByPolicy[policyId] = PolicySelectionRecord(mode: mode, selectionData: data)
            SharedChildStore.saveSnapshot(snapshot)
            applyEnforcement(snapshot: snapshot)
        }
    }
    #endif

    public func tokenSummary(
        for policyId: String,
        snapshot: ChildEnforcementSnapshot? = SharedChildStore.loadSnapshot()
    ) -> (mode: PolicySelectionMode, appCount: Int, categoryCount: Int, domainCount: Int) {
        #if canImport(FamilyControls)
        let pair = selection(for: policyId, snapshot: snapshot)
        return (
            pair.mode,
            pair.selection.applicationTokens.count,
            pair.selection.categoryTokens.count,
            pair.selection.webDomainTokens.count
        )
        #else
        return (.blockSelected, 0, 0, 0)
        #endif
    }

    public func registerSchedules(from policies: [SharedWeeklyPolicy], timeZone: TimeZone = .current) {
        #if canImport(DeviceActivity) && canImport(FamilyControls)
        guard authStatus == "approved" else { return }
        let center = DeviceActivityCenter()
        center.stopMonitoring()
        let specs = ChildPolicyScheduler.buildScheduleSpecs(policies: policies)
        for spec in specs {
            var start = DateComponents()
            start.hour = spec.startHour
            start.minute = spec.startMinute
            start.timeZone = timeZone

            var end = DateComponents()
            end.hour = spec.endHour
            end.minute = spec.endMinute
            end.timeZone = timeZone

            let schedule = DeviceActivitySchedule(
                intervalStart: start,
                intervalEnd: end,
                repeats: true
            )
            let name = DeviceActivityName(spec.activityName)
            try? center.startMonitoring(name, during: schedule)
        }
        #endif
    }

    public func applyEnforcement(snapshot: ChildEnforcementSnapshot?, now: Date = Date()) {
        guard authStatus == "approved" || snapshot == nil || snapshot?.subscriptionEnded == true else {
            return
        }
        ManagedSettingsEnforcer.applyCurrentState(snapshot: snapshot, now: now)
    }

    public func clearAll() {
        #if canImport(DeviceActivity)
        DeviceActivityCenter().stopMonitoring()
        #endif
        ManagedSettingsEnforcer.clearAll()
    }
}
