import Foundation

#if canImport(FamilyControls)
import FamilyControls
#endif
#if canImport(ManagedSettings)
import ManagedSettings
#endif

// MARK: - App Group Constants

public enum FamilyPhoneAppGroup {
    public static let identifier = "group.app.familyphone"
    public static let snapshotKey = "child_enforcement_snapshot_v1"
    public static let pendingShieldRequestKey = "child_pending_shield_request_v1"

    public static var defaults: UserDefaults {
        UserDefaults(suiteName: identifier) ?? .standard
    }
}

// MARK: - Shared Codable Models

public struct SharedWeeklyWindow: Codable, Equatable, Sendable {
    /// JS weekday encoding: 0=Sun, 1=Mon, ..., 6=Sat.
    public var days: [Int]
    /// 24-hour "HH:mm" local start time.
    public var start: String
    /// 24-hour "HH:mm" local end time.
    public var end: String

    public init(days: [Int], start: String, end: String) {
        self.days = days
        self.start = start
        self.end = end
    }
}

public struct SharedWeeklyPolicy: Codable, Equatable, Sendable, Identifiable {
    public var id: String
    public var name: String
    public var color: String
    public var isDefault: Bool
    public var windows: [SharedWeeklyWindow]

    public init(id: String, name: String, color: String, isDefault: Bool, windows: [SharedWeeklyWindow]) {
        self.id = id
        self.name = name
        self.color = color
        self.isDefault = isDefault
        self.windows = windows
    }
}

public enum PolicySelectionMode: String, Codable, Equatable, Sendable, CaseIterable {
    case allowOnly
    case blockSelected

    public var displayTitle: String {
        switch self {
        case .allowOnly: return "Allow Selected Only"
        case .blockSelected: return "Block Selected Only"
        }
    }
}

public struct PolicySelectionRecord: Codable, Equatable, Sendable {
    public var mode: PolicySelectionMode
    public var selectionData: Data

    public init(mode: PolicySelectionMode, selectionData: Data) {
        self.mode = mode
        self.selectionData = selectionData
    }
}

public struct ChildEnforcementSnapshot: Codable, Equatable, Sendable {
    public var childName: String
    public var deviceId: String
    public var activePolicyId: String
    public var activePolicyName: String
    public var activePolicyColor: String
    public var parentModeUntil: Int64
    public var extraTimeUntil: Int64
    public var subscriptionEnded: Bool
    public var webAutoFilterEnabled: Bool
    public var denyAppRemoval: Bool
    public var denyAppInstallation: Bool
    public var denyInAppPurchases: Bool
    public var weeklyPolicies: [SharedWeeklyPolicy]
    public var selectionsByPolicy: [String: PolicySelectionRecord]
    public var timeZoneId: String

    public init(
        childName: String,
        deviceId: String,
        activePolicyId: String,
        activePolicyName: String,
        activePolicyColor: String,
        parentModeUntil: Int64 = 0,
        extraTimeUntil: Int64 = 0,
        subscriptionEnded: Bool = false,
        webAutoFilterEnabled: Bool = false,
        denyAppRemoval: Bool = true,
        denyAppInstallation: Bool = false,
        denyInAppPurchases: Bool = false,
        weeklyPolicies: [SharedWeeklyPolicy] = [],
        selectionsByPolicy: [String: PolicySelectionRecord] = [:],
        timeZoneId: String = TimeZone.current.identifier
    ) {
        self.childName = childName
        self.deviceId = deviceId
        self.activePolicyId = activePolicyId
        self.activePolicyName = activePolicyName
        self.activePolicyColor = activePolicyColor
        self.parentModeUntil = parentModeUntil
        self.extraTimeUntil = extraTimeUntil
        self.subscriptionEnded = subscriptionEnded
        self.webAutoFilterEnabled = webAutoFilterEnabled
        self.denyAppRemoval = denyAppRemoval
        self.denyAppInstallation = denyAppInstallation
        self.denyInAppPurchases = denyInAppPurchases
        self.weeklyPolicies = weeklyPolicies
        self.selectionsByPolicy = selectionsByPolicy
        self.timeZoneId = timeZoneId
    }
}

public struct PendingShieldTimeRequest: Codable, Equatable, Sendable {
    public var requestedAt: Int64
    public var contextLabel: String

    public init(requestedAt: Int64, contextLabel: String) {
        self.requestedAt = requestedAt
        self.contextLabel = contextLabel
    }
}

// MARK: - App Group Persistence

public enum SharedChildStore {
    public static func loadSnapshot(defaults: UserDefaults = FamilyPhoneAppGroup.defaults) -> ChildEnforcementSnapshot? {
        guard let data = defaults.data(forKey: FamilyPhoneAppGroup.snapshotKey) else {
            return nil
        }
        return try? JSONDecoder().decode(ChildEnforcementSnapshot.self, from: data)
    }

    public static func saveSnapshot(
        _ snapshot: ChildEnforcementSnapshot,
        defaults: UserDefaults = FamilyPhoneAppGroup.defaults
    ) {
        if let data = try? JSONEncoder().encode(snapshot) {
            defaults.set(data, forKey: FamilyPhoneAppGroup.snapshotKey)
        }
    }

    public static func clearSnapshot(defaults: UserDefaults = FamilyPhoneAppGroup.defaults) {
        defaults.removeObject(forKey: FamilyPhoneAppGroup.snapshotKey)
        defaults.removeObject(forKey: FamilyPhoneAppGroup.pendingShieldRequestKey)
    }

    public static func recordPendingShieldRequest(
        label: String,
        at: Int64 = Int64(Date().timeIntervalSince1970),
        defaults: UserDefaults = FamilyPhoneAppGroup.defaults
    ) {
        let req = PendingShieldTimeRequest(requestedAt: at, contextLabel: String(label.prefix(80)))
        if let data = try? JSONEncoder().encode(req) {
            defaults.set(data, forKey: FamilyPhoneAppGroup.pendingShieldRequestKey)
        }
    }

    public static func consumePendingShieldRequest(
        defaults: UserDefaults = FamilyPhoneAppGroup.defaults
    ) -> PendingShieldTimeRequest? {
        guard let data = defaults.data(forKey: FamilyPhoneAppGroup.pendingShieldRequestKey) else {
            return nil
        }
        defaults.removeObject(forKey: FamilyPhoneAppGroup.pendingShieldRequestKey)
        return try? JSONDecoder().decode(PendingShieldTimeRequest.self, from: data)
    }
}

// MARK: - Policy Scheduler (Pure Foundation)

public enum ChildPolicyScheduler {
    public struct ScheduleSpec: Equatable, Sendable {
        public let activityName: String
        public let startHour: Int
        public let startMinute: Int
        public let endHour: Int
        public let endMinute: Int
        public let policyId: String

        public init(
            activityName: String,
            startHour: Int,
            startMinute: Int,
            endHour: Int,
            endMinute: Int,
            policyId: String
        ) {
            self.activityName = activityName
            self.startHour = startHour
            self.startMinute = startMinute
            self.endHour = endHour
            self.endMinute = endMinute
            self.policyId = policyId
        }
    }

    public static func parseHHMM(_ value: String) -> (hour: Int, minute: Int)? {
        let parts = value.split(separator: ":", omittingEmptySubsequences: false)
        guard parts.count == 2,
              parts[0].count == 2,
              parts[1].count == 2,
              let h = Int(parts[0]),
              let m = Int(parts[1]),
              (0...23).contains(h),
              (0...59).contains(m) else {
            return nil
        }
        return (h, m)
    }

    /// Mirrors hosted/locations.py weekday numbering (0=Sun..6=Sat) and overnight wraparound semantics.
    public static func activePolicy(
        policies: [SharedWeeklyPolicy],
        at date: Date,
        timeZone: TimeZone = .current
    ) -> SharedWeeklyPolicy? {
        guard !policies.isEmpty else { return nil }
        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = timeZone
        let comps = cal.dateComponents([.weekday, .hour, .minute], from: date)
        guard let appleWeekday = comps.weekday,
              let hour = comps.hour,
              let minute = comps.minute else {
            return policies.first(where: \.isDefault) ?? policies.first
        }
        // Apple Calendar weekday: 1=Sun..7=Sat -> JS weekday: 0=Sun..6=Sat
        let jsDay = (appleWeekday + 6) % 7
        let prevJsDay = (jsDay + 6) % 7
        let curMin = hour * 60 + minute

        for policy in policies where !policy.isDefault {
            for win in policy.windows {
                guard let startHM = parseHHMM(win.start),
                      let endHM = parseHHMM(win.end),
                      !win.days.isEmpty else { continue }
                let startMin = startHM.hour * 60 + startHM.minute
                let endMin = endHM.hour * 60 + endHM.minute
                if startMin == endMin { continue }
                if startMin < endMin {
                    if win.days.contains(jsDay) && curMin >= startMin && curMin < endMin {
                        return policy
                    }
                } else {
                    if win.days.contains(jsDay) && curMin >= startMin {
                        return policy
                    }
                    if win.days.contains(prevJsDay) && curMin < endMin {
                        return policy
                    }
                }
            }
        }
        return policies.first(where: \.isDefault) ?? policies.first
    }

    /// Scans the next 7 days of window boundaries and returns the earliest date where the active policy changes.
    public static func nextTransitionDate(
        policies: [SharedWeeklyPolicy],
        after date: Date,
        timeZone: TimeZone = .current
    ) -> Date? {
        guard let currentPolicy = activePolicy(policies: policies, at: date, timeZone: timeZone) else {
            return nil
        }
        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = timeZone
        let startOfDay = cal.startOfDay(for: date)
        var candidates: [Date] = []

        var hhmmSet: Set<String> = []
        for pol in policies where !pol.isDefault {
            for win in pol.windows {
                if parseHHMM(win.start) != nil { hhmmSet.insert(win.start) }
                if parseHHMM(win.end) != nil { hhmmSet.insert(win.end) }
            }
        }
        guard !hhmmSet.isEmpty else { return nil }

        for dayOffset in 0...7 {
            guard let dayBase = cal.date(byAdding: .day, value: dayOffset, to: startOfDay) else { continue }
            for hhmm in hhmmSet {
                guard let hm = parseHHMM(hhmm),
                      let candidate = cal.date(bySettingHour: hm.hour, minute: hm.minute, second: 0, of: dayBase),
                      candidate > date else { continue }
                candidates.append(candidate)
            }
        }

        for candidate in candidates.sorted() {
            let nextPol = activePolicy(policies: policies, at: candidate, timeZone: timeZone)
            if nextPol?.id != currentPolicy.id {
                return candidate
            }
        }
        return nil
    }

    /// Deduplicates distinct (start, end) intervals across non-default policies, capped below Apple's 20-activity limit.
    public static func buildScheduleSpecs(
        policies: [SharedWeeklyPolicy],
        maxCount: Int = 18
    ) -> [ScheduleSpec] {
        let cap = max(0, min(18, maxCount))
        var seen: Set<String> = []
        var specs: [ScheduleSpec] = []

        for policy in policies where !policy.isDefault {
            for win in policy.windows {
                guard let startHM = parseHHMM(win.start),
                      let endHM = parseHHMM(win.end),
                      !win.days.isEmpty else { continue }
                if startHM == endHM { continue }
                let key = "\(win.start)-\(win.end)"
                if seen.contains(key) { continue }
                seen.insert(key)
                let cleanStart = win.start.replacingOccurrences(of: ":", with: "")
                let cleanEnd = win.end.replacingOccurrences(of: ":", with: "")
                specs.append(ScheduleSpec(
                    activityName: "fp_\(cleanStart)_\(cleanEnd)",
                    startHour: startHM.hour,
                    startMinute: startHM.minute,
                    endHour: endHM.hour,
                    endMinute: endHM.minute,
                    policyId: policy.id
                ))
                if specs.count >= cap {
                    return specs
                }
            }
        }
        return specs
    }
}

// MARK: - ManagedSettings Enforcer

public enum ManagedSettingsEnforcer {
    public static func applyCurrentState(snapshot: ChildEnforcementSnapshot?, now: Date = Date()) {
        #if canImport(ManagedSettings) && canImport(FamilyControls)
        let store = ManagedSettingsStore()
        let nowSec = Int64(now.timeIntervalSince1970)

        guard let snapshot = snapshot,
              !snapshot.subscriptionEnded,
              nowSec >= snapshot.parentModeUntil,
              nowSec >= snapshot.extraTimeUntil else {
            store.clearAllSettings()
            return
        }

        let tz = TimeZone(identifier: snapshot.timeZoneId) ?? .current
        let resolvedPolicy = ChildPolicyScheduler.activePolicy(
            policies: snapshot.weeklyPolicies,
            at: now,
            timeZone: tz
        )
        let defaultPolicy = snapshot.weeklyPolicies.first(where: \.isDefault)

        let record: PolicySelectionRecord? = {
            if let pol = resolvedPolicy, let rec = snapshot.selectionsByPolicy[pol.id] {
                return rec
            }
            if let def = defaultPolicy, let rec = snapshot.selectionsByPolicy[def.id] {
                return rec
            }
            return nil
        }()

        if let record = record,
           let selection = try? JSONDecoder().decode(FamilyActivitySelection.self, from: record.selectionData) {
            switch record.mode {
            case .allowOnly:
                // Safety guard: never shield all apps with an empty allowlist before setup finishes.
                if selection.applicationTokens.isEmpty {
                    store.shield.applications = nil
                    store.shield.applicationCategories = nil
                } else {
                    store.shield.applications = nil
                    store.shield.applicationCategories = .all(except: selection.applicationTokens)
                }
                store.shield.webDomains = selection.webDomainTokens.isEmpty ? nil : selection.webDomainTokens
            case .blockSelected:
                store.shield.applications = selection.applicationTokens.isEmpty ? nil : selection.applicationTokens
                store.shield.applicationCategories = selection.categoryTokens.isEmpty
                    ? nil
                    : .specific(selection.categoryTokens)
                store.shield.webDomains = selection.webDomainTokens.isEmpty ? nil : selection.webDomainTokens
            }
        } else {
            store.shield.applications = nil
            store.shield.applicationCategories = nil
            store.shield.webDomains = nil
        }

        store.webContent.blockedByFilter = snapshot.webAutoFilterEnabled ? .auto() : nil
        store.application.denyAppRemoval = snapshot.denyAppRemoval
        store.application.denyAppInstallation = snapshot.denyAppInstallation
        store.appStore.denyInAppPurchases = snapshot.denyInAppPurchases
        #endif
    }

    public static func clearAll() {
        #if canImport(ManagedSettings)
        ManagedSettingsStore().clearAllSettings()
        #endif
    }
}
