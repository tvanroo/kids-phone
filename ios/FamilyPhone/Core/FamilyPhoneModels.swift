import Foundation

// MARK: - Core Household Models

public struct PlanInfo: Sendable, Equatable {
    public let id: String
    public let kind: String
    public let interval: String
    public let end: Int64
    public let renew: Bool
    public let available: Bool
    public let ownerDisplay: String
    public let source: String
}

public struct WeeklyWindow: Sendable, Equatable, Identifiable {
    public var id: String { "\(days.sorted().map(String.init).joined(separator: ","))|\(start)-\(end)" }
    public var days: [Int] // JS weekday encoding: 0=Sun, 1=Mon, ..., 6=Sat
    public var start: String
    public var end: String
}

public struct WeeklyPolicy: Sendable, Equatable, Identifiable {
    public var id: String
    public var name: String
    public var color: String
    public var isDefault: Bool
    public var apps: [String]
    public var windows: [WeeklyWindow]
}

public struct SchoolZone: Sendable, Equatable {
    public var enabled: Bool
    public var label: String
    public var lat: Double
    public var lon: Double
    public var radiusMeters: Int
    public var graceMinutes: Int
}

public struct SchoolAlert: Sendable, Equatable, Identifiable {
    public let id: String
    public let child: String
    public let device: String
    public let state: String
    public let schoolLabel: String
    public let triggeredAt: Int64
    public let returnedAt: Int64?
    public let lat: Double
    public let lon: Double
    public let distanceMeters: Int
    public let dismissedBy: String
}

public struct PhoneSummary: Sendable, Equatable, Identifiable {
    public let id: String
    public let child: String
    public let confirmed: Bool
    public let status: String
    public let model: String
    public let platform: String
    public let screenTimeAuth: String
    public let last: Int64
    public let network: String
    public let isOwner: Bool
    public let inParentMode: Bool
    public let managedKiosk: Bool
    public let lockInterrupted: Bool
    public let hasPin: Bool
    public let pinKind: String
    public let activePolicy: String
    public let pendingActions: [String]
    public let installedApps: [String: String]
    public let quarantinedApps: [String: String]
    public let locationAccess: String
}

public struct ChildProfile: Sendable, Equatable, Identifiable {
    public var id: String { name }
    public let name: String
    public let profile: String
    public let phoneNumber: String
    public let email: String
    public let address: String
    public let dns: String
    public let vpn: String
    public let playStoreMode: String
}

public struct PendingRequestItem: Sendable, Equatable, Identifiable {
    public let id: String
    public let child: String
    public let device: String
    public let kind: String
    public let state: String
    public let until: Int64
    public let revision: Int64?
    public let minutes: Int?
    public let pkg: String?
    public let label: String?
    public let scope: String?
}

public struct AuditLogEntry: Sendable, Equatable, Identifiable {
    public let id: String
    public let at: Int64
    public let event: String
    public let device: String
    public let child: String
    public let detail: String
    public let lat: Double?
    public let lon: Double?
}

public struct TrackPoint: Sendable, Equatable, Identifiable {
    public var id: Int64 { atSec }
    public let atSec: Int64
    public let lat: Double
    public let lon: Double
    public let acc: Int
    public let speed: Double
    public let battery: Int
}

public struct ChildLocation: Sendable, Equatable, Identifiable {
    public var id: String { child }
    public let child: String
    public let device: String
    public let model: String
    public let atSec: Int64
    public let lat: Double
    public let lon: Double
    public let acc: Int
    public let speed: Double
    public let battery: Int
}

public struct FamilyMember: Sendable, Equatable, Identifiable {
    public var id: String { name }
    public let name: String
    public let role: String
    public let inviteExpires: Int64
    public let email: String
    public let phone: String
    public let fullName: String
}

public struct ParentPinInfo: Sendable, Equatable {
    public let hasPin: Bool
    public let pinKind: String
    public let updatedAt: Int64
}

public struct PairingOffer: Sendable, Equatable {
    public let child: String
    public let payload: String
    public let expiresAt: Int64
}

public struct AppTileItem: Sendable, Equatable, Identifiable {
    public var id: String { pkg }
    public let pkg: String
    public let pkgs: [String]
    public let label: String
}

public struct HouseholdState: Sendable {
    public let user: String
    public let role: String
    public let accountEmail: String
    public let accountPhone: String
    public let timezone: String
    public let timeFormat: String
    public let revision: Int64
    public let available: Bool
    public let plan: PlanInfo?
    public let profiles: [String]
    public let children: [ChildProfile]
    public let phones: [PhoneSummary]
    public let weeklyPolicies: [String: [WeeklyPolicy]]
    public let schoolZones: [String: SchoolZone]
    public let schoolAlerts: [SchoolAlert]
    public let pendingRequests: [PendingRequestItem]
    public let auditLog: [AuditLogEntry]
    public let latestLocations: [String: ChildLocation]
    public let catalog: [String: String]
    public let iconDigests: [String: String]
    public let members: [FamilyMember]
    public let parentPinStatus: [String: ParentPinInfo]
    public let lastPairingOffer: PairingOffer?
    public let lastInvitationCode: String?
    public let lastInvitePhone: String
    public let lastInviteEmail: String
    public let rawDict: [String: Any]
    public let signedOut: Bool

    public var canEdit: Bool { available && role != "viewer" }
    public var isOwner: Bool { role == "owner" }
    public var is24h: Bool { timeFormat == "24h" }
    public var myPinInfo: ParentPinInfo? { parentPinStatus[user] }
    public var activeSchoolAlerts: [SchoolAlert] { schoolAlerts.filter { $0.state == "active" } }
    public var childNames: [String] { children.map(\.name) }

    public func phones(for child: String) -> [PhoneSummary] {
        phones.filter { $0.child == child }
    }

    public func childProtectionPill(for child: String) -> (text: String, kind: String) {
        let list = phones(for: child)
        let dns = children.first(where: { $0.name == child })?.dns ?? ""
        if list.isEmpty { return ("Connect Phone", "muted") }
        if list.contains(where: { !$0.confirmed }) { return ("Confirm Code", "warn") }
        if list.contains(where: { $0.status == "Parent mode" }) { return ("Parent Mode", "warn") }
        if list.contains(where: {
            let lower = $0.status.lowercased()
            if lower.contains("screen time protected") { return true }
            return (lower.contains("locked kiosk") || lower.contains("child lock")) && (dns.isEmpty || $0.network == "matched")
        }) {
            return ("Child Lock On", "ok")
        }
        return ("Setup Needed", "warn")
    }

    public func installedAppsMap(for child: String) -> [String: String] {
        var map: [String: String] = [:]
        for p in phones(for: child) where p.confirmed {
            for (k, v) in p.installedApps {
                map[k] = v
            }
        }
        return map
    }

    public func friendlyDeviceLabel(_ deviceId: String, child: String? = nil) -> String {
        if let p = phones.first(where: { $0.id == deviceId }) {
            let m = p.model.trimmingCharacters(in: .whitespacesAndNewlines)
            if !m.isEmpty {
                return m.lowercased().hasPrefix(p.child.lowercased()) ? m : "\(p.child)'s \(m)"
            }
            return p.platform == "ios" ? "\(p.child)'s iPhone" : "\(p.child)'s Android Phone"
        }
        if let child = child, !child.isEmpty {
            return "\(child)'s Phone"
        }
        return "Phone \(String(deviceId.suffix(6)))"
    }
}

// MARK: - App Deduplication & Policy Helpers

public struct ScheduleGridRow: Equatable, Identifiable {
    public let hour: Int
    public let dayOffset: Int

    public var id: String { "\(dayOffset)-\(hour)" }

    public init(hour: Int, dayOffset: Int) {
        self.hour = hour
        self.dayOffset = dayOffset
    }
}

public enum FamilyPhoneHelpers {
    public static let blockedStorePackages: Set<String> = [
        "com.android.vending",
        "com.sec.android.app.samsungapps",
        "com.amazon.venezia",
        "com.huawei.appmarket",
        "com.xiaomi.mipicks",
        "org.fdroid.fdroid",
    ]

    public struct OemGroup: Sendable {
        public let id: String
        public let title: String
        public let pkgs: [String]
    }

    public static let oemStarterGroups: [OemGroup] = [
        OemGroup(id: "phone", title: "Phone", pkgs: ["com.google.android.dialer", "com.samsung.android.dialer", "com.android.dialer"]),
        OemGroup(id: "messages", title: "Messages", pkgs: ["com.google.android.apps.messaging", "com.samsung.android.messaging", "com.android.messaging"]),
        OemGroup(id: "clock", title: "Clock", pkgs: ["com.google.android.deskclock", "com.sec.android.app.clockpackage", "com.android.deskclock"]),
        OemGroup(id: "calculator", title: "Calculator", pkgs: ["com.google.android.calculator", "com.sec.android.app.popupcalculator", "com.android.calculator2"]),
        OemGroup(id: "contacts", title: "Contacts", pkgs: ["com.google.android.contacts", "com.samsung.android.app.contacts", "com.android.contacts"]),
        OemGroup(id: "calendar", title: "Calendar", pkgs: ["com.google.android.calendar", "com.samsung.android.calendar", "com.android.calendar"]),
        OemGroup(id: "camera", title: "Camera", pkgs: ["com.google.android.GoogleCamera", "com.sec.android.app.camera", "com.android.camera2"]),
        OemGroup(id: "photos", title: "Photos & Gallery", pkgs: ["com.google.android.apps.photos", "com.sec.android.gallery3d", "com.android.gallery3d"]),
        OemGroup(id: "chrome", title: "Chrome", pkgs: ["com.android.chrome"]),
        OemGroup(id: "sbrowser", title: "Browser", pkgs: ["com.sec.android.app.sbrowser"]),
        OemGroup(id: "gmail", title: "Gmail", pkgs: ["com.google.android.gm"]),
    ]

    private static let pkgToGroup: [String: OemGroup] = {
        var out: [String: OemGroup] = [:]
        for g in oemStarterGroups {
            for p in g.pkgs { out[p] = g }
        }
        return out
    }()

    public static func cleanAppTitle(_ raw: String) -> String {
        let stripped = raw.replacingOccurrences(
            of: #"\s*\((Google|Samsung)\)$"#,
            with: "",
            options: [.regularExpression, .caseInsensitive]
        ).trimmingCharacters(in: .whitespacesAndNewlines)
        return stripped.isEmpty ? raw : stripped
    }

    public static func appVendorQualifier(_ pkg: String) -> String {
        let p = pkg.lowercased()
        if p.hasPrefix("com.google.") || p == "com.android.chrome" || p == "com.android.vending" { return "Google" }
        if p.hasPrefix("com.samsung.") || p.hasPrefix("com.sec.") { return "Samsung" }
        if p.hasPrefix("com.microsoft.") { return "Microsoft" }
        if p.hasPrefix("com.apple.") { return "Apple" }
        if p.hasPrefix("org.mozilla.") { return "Mozilla" }
        if p.hasPrefix("com.amazon.") { return "Amazon" }
        if p.hasPrefix("com.facebook.") || p.hasPrefix("com.instagram.") || p.hasPrefix("com.whatsapp.") { return "Meta" }
        if p.hasPrefix("com.android.") { return "System" }
        let parts = p.split(separator: ".").map(String.init)
        let ignored: Set<String> = ["app", "apps", "android", "mobile"]
        let seg = (parts.count > 1 && !ignored.contains(parts[1])) ? parts[1] : (parts.last ?? "App")
        return seg.prefix(1).uppercased() + seg.dropFirst()
    }

    public static func disambiguateAppLabels(
        entries: [(String, String)],
        collisionReference: [String: String]? = nil
    ) -> [(String, String)] {
        let source: [(String, String)] = collisionReference.map { ref in
            ref.filter { !blockedStorePackages.contains($0.key) }
                .map { ($0.key, cleanAppTitle($0.value.isEmpty ? $0.key : $0.value)) }
        } ?? entries.map { ($0.0, cleanAppTitle($0.1.isEmpty ? $0.0 : $0.1)) }

        var baseCounts: [String: Int] = [:]
        for (_, base) in source {
            baseCounts[base.lowercased(), default: 0] += 1
        }
        let prelim = entries.map { (pkg, raw) -> (String, String, String) in
            let base = cleanAppTitle(raw.isEmpty ? pkg : raw)
            let label = (baseCounts[base.lowercased()] ?? 0) > 1 ? "\(base) (\(appVendorQualifier(pkg)))" : base
            return (pkg, base, label)
        }
        var secondCounts: [String: Int] = [:]
        for (_, _, lbl) in prelim {
            secondCounts[lbl.lowercased(), default: 0] += 1
        }
        return prelim.map { (pkg, base, lbl) in
            let final = (secondCounts[lbl.lowercased()] ?? 0) > 1
                ? "\(base) (\(pkg.split(separator: ".").last.map(String.init) ?? pkg))"
                : lbl
            return (pkg, final)
        }
    }

    public static func buildPolicyEditorItems(
        installedMap: [String: String],
        catalog: [String: String],
        existingApps: [String]?
    ) -> (items: [AppTileItem], selected: Set<String>) {
        let cleanInstalled = installedMap.filter { !blockedStorePackages.contains($0.key) }
        let rawDraft = (existingApps ?? [
            "com.samsung.android.dialer",
            "com.google.android.dialer",
            "com.sec.android.app.clockpackage",
            "com.google.android.deskclock",
        ]).filter { !blockedStorePackages.contains($0) }

        if !cleanInstalled.isEmpty {
            let disambig = disambiguateAppLabels(
                entries: cleanInstalled.map { ($0.key, $0.value) },
                collisionReference: cleanInstalled
            )
            let items = disambig
                .map { AppTileItem(pkg: $0.0, pkgs: [$0.0], label: $0.1) }
                .sorted { ($0.label.lowercased(), $0.pkg) < ($1.label.lowercased(), $1.pkg) }
            var selected = Set(rawDraft.filter { cleanInstalled[$0] != nil })
            if selected.isEmpty && !rawDraft.isEmpty {
                for p in rawDraft {
                    if let g = pkgToGroup[p] {
                        for alt in g.pkgs where cleanInstalled[alt] != nil {
                            selected.insert(alt)
                        }
                    }
                }
            }
            return (items, selected)
        }

        var items: [AppTileItem] = []
        var covered: Set<String> = []
        for g in oemStarterGroups {
            let active = g.pkgs.filter { !blockedStorePackages.contains($0) }
            covered.formUnion(active)
            if let first = active.first {
                items.append(AppTileItem(pkg: first, pkgs: active, label: g.title))
            }
        }
        var extras: [(String, String)] = []
        for p in rawDraft where covered.insert(p).inserted {
            let title = catalog[p] ?? (p.split(separator: ".").last.map(String.init) ?? p)
            extras.append((p, title))
        }
        for (pkg, lbl) in disambiguateAppLabels(entries: extras) {
            items.append(AppTileItem(pkg: pkg, pkgs: [pkg], label: lbl))
        }
        let sortedItems = items.sorted { ($0.label.lowercased(), $0.pkg) < ($1.label.lowercased(), $1.pkg) }
        var selected = Set(rawDraft)
        for item in sortedItems where item.pkgs.count > 1 && item.pkgs.contains(where: { selected.contains($0) }) {
            selected.formUnion(item.pkgs)
        }
        return (sortedItems, selected)
    }

    public static func resolveVisiblePolicyApps(
        installedMap: [String: String],
        catalog: [String: String],
        rawPkgs: [String]
    ) -> [(pkg: String, label: String)] {
        let cleanInstalled = installedMap.filter { !blockedStorePackages.contains($0.key) }
        var seen: Set<String> = []
        let uniquePkgs = rawPkgs.filter { !blockedStorePackages.contains($0) && seen.insert($0).inserted }
        if !cleanInstalled.isEmpty {
            let present = uniquePkgs.compactMap { pkg -> (String, String)? in
                guard let instTitle = cleanInstalled[pkg] else { return nil }
                return (pkg, instTitle.isEmpty ? (catalog[pkg] ?? pkg) : instTitle)
            }
            return disambiguateAppLabels(entries: present, collisionReference: cleanInstalled)
                .sorted { ($0.1.lowercased(), $0.0) < ($1.1.lowercased(), $1.0) }
                .map { (pkg: $0.0, label: $0.1) }
        }
        var seenGroups: Set<String> = []
        var entries: [(String, String)] = []
        for pkg in uniquePkgs {
            if let g = pkgToGroup[pkg] {
                if seenGroups.insert(g.id).inserted, let first = g.pkgs.first {
                    entries.append((first, g.title))
                }
            } else {
                let title = catalog[pkg] ?? (pkg.split(separator: ".").last.map(String.init) ?? pkg)
                entries.append((pkg, title))
            }
        }
        return disambiguateAppLabels(entries: entries)
            .sorted { ($0.1.lowercased(), $0.0) < ($1.1.lowercased(), $1.0) }
            .map { (pkg: $0.0, label: $0.1) }
    }

    public static func activePolicyAt(policies: [WeeklyPolicy], day: Int, hour: Int) -> WeeklyPolicy? {
        guard !policies.isEmpty else { return nil }
        let probe = String(format: "%02d:30", hour)
        let prevDay = (day + 6) % 7
        let fallback = policies.first(where: { $0.isDefault }) ?? policies.first
        for pol in policies where !pol.isDefault {
            for win in pol.windows {
                let hasToday = win.days.contains(day)
                let hasPrev = win.days.contains(prevDay)
                let hit = win.start < win.end
                    ? (hasToday && probe >= win.start && probe < win.end)
                    : ((hasToday && probe >= win.start) || (hasPrev && probe < win.end))
                if hit { return pol }
            }
        }
        return fallback
    }

    public static func isBedtimePolicy(_ policy: WeeklyPolicy) -> Bool {
        let lower = policy.name.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        return !policy.isDefault && (
            policy.id == "bedtime"
            || lower.contains("bed")
            || lower.contains("sleep")
            || lower.contains("night")
        )
    }

    private static func parseHour(_ hhmm: String) -> Int? {
        let parts = hhmm.split(separator: ":")
        guard let first = parts.first, let h = Int(first), (0...23).contains(h) else { return nil }
        return h
    }

    public static func visibleScheduleRows(policies: [WeeklyPolicy], showAll24Hours: Bool = false) -> [ScheduleGridRow] {
        if showAll24Hours {
            return (0...23).map { ScheduleGridRow(hour: $0, dayOffset: 0) }
        }

        var minHour = 7
        var maxHour = 22
        var postMidnightEnd: Int?

        for pol in policies where !pol.isDefault {
            let isBed = isBedtimePolicy(pol)
            for win in pol.windows {
                if let startHour = parseHour(win.start) {
                    if !isBed && (4...6).contains(startHour) {
                        minHour = min(minHour, startHour)
                    }
                    if startHour == 23 {
                        maxHour = 23
                    }
                    if isBed && (0...3).contains(startHour) {
                        maxHour = 23
                        postMidnightEnd = max(postMidnightEnd ?? 0, startHour)
                    }
                }
                if let endHour = parseHour(win.end) {
                    if (4...6).contains(endHour) {
                        minHour = min(minHour, endHour)
                    }
                    if endHour == 23 {
                        maxHour = 23
                    }
                    if !isBed && (0...3).contains(endHour) {
                        maxHour = 23
                        postMidnightEnd = max(postMidnightEnd ?? 0, endHour)
                    }
                }
            }
        }

        for day in 0...6 {
            for h in 5...6 {
                if let active = activePolicyAt(policies: policies, day: day, hour: h), !isBedtimePolicy(active) {
                    minHour = min(minHour, h)
                }
            }
            if let active23 = activePolicyAt(policies: policies, day: day, hour: 23), !isBedtimePolicy(active23) {
                maxHour = 23
            }
            if let bedAt3 = activePolicyAt(policies: policies, day: day, hour: 3), isBedtimePolicy(bedAt3) {
                for h in 0...2 {
                    if let active = activePolicyAt(policies: policies, day: day, hour: h), !isBedtimePolicy(active) {
                        maxHour = 23
                        postMidnightEnd = max(postMidnightEnd ?? 0, h + 1)
                    }
                }
            }
        }

        var rows = (minHour...maxHour).map { ScheduleGridRow(hour: $0, dayOffset: 0) }
        if let pmEnd = postMidnightEnd {
            rows.append(contentsOf: (0...min(pmEnd, 3)).map { ScheduleGridRow(hour: $0, dayOffset: 1) })
        }
        return rows
    }

    public static func diffNewIds(current: Set<String>, previous: Set<String>) -> Set<String> {
        current.subtracting(previous)
    }

    public static func formatClock(_ hhmm: String, is24h: Bool) -> String {
        if is24h { return hhmm }
        let parts = hhmm.split(separator: ":")
        guard parts.count == 2, let h = Int(parts[0]) else { return hhmm }
        let suffix = h >= 12 ? "PM" : "AM"
        let h12 = (h % 12 == 0) ? 12 : (h % 12)
        return "\(h12):\(parts[1]) \(suffix)"
    }

    public static func formatDays(_ days: [Int]) -> String {
        let sorted = Array(Set(days)).sorted()
        switch sorted {
        case [1, 2, 3, 4, 5]: return "Mon–Fri"
        case [0, 6]: return "Sat–Sun"
        case [0, 1, 2, 3, 4]: return "Sun–Thu"
        case [5, 6]: return "Fri–Sat"
        case [0, 1, 2, 3, 4, 5, 6]: return "Every day"
        default:
            let names = ["Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat"]
            return sorted.compactMap { (0..<7).contains($0) ? names[$0] : nil }.joined(separator: ", ")
        }
    }

    public static func formatDistanceAway(_ meters: Int) -> String {
        let m = max(0, meters)
        if m < 200 { return "\(m) m away" }
        return String(format: "%.1f mi away", Double(m) / 1609.344)
    }

    public static func formatSchoolAlertTitle(_ alert: SchoolAlert) -> String {
        "\(alert.child) is away from \(alert.schoolLabel.isEmpty ? "School" : alert.schoolLabel)"
    }

    public static func formatSchoolAlertSubtitle(_ alert: SchoolAlert) -> String {
        "Outside School Hours zone · \(formatDistanceAway(alert.distanceMeters))"
    }

    public static func formatRequestTitle(_ item: PendingRequestItem, catalog: [String: String]) -> String {
        let lbl = (item.label?.isEmpty == false ? item.label : nil)
            ?? item.pkg.map { catalog[$0] ?? $0 }
        switch item.kind {
        case "unlock": return "\(item.child) wants parent mode"
        case "time": return "\(item.child) asks for extra time"
        case "schedule": return "\(item.child) asks for a schedule exception"
        case "app": return "\(item.child) asks to open \(lbl ?? "an app")"
        case "install": return "\(item.child) asks to install \(lbl ?? "an app")"
        case "quarantine": return "\(item.child) downloaded \(lbl ?? "a new app")"
        default: return "Request from \(item.child)"
        }
    }

    public static func formatPlanHeadline(_ plan: PlanInfo?) -> String {
        guard let plan = plan else { return "No active plan" }
        if !plan.available { return "Plan ended · cloud management paused" }
        let df = DateFormatter()
        df.dateStyle = .medium
        let endText = df.string(from: Date(timeIntervalSince1970: TimeInterval(plan.end)))
        if plan.kind == "trial" {
            return "14-day free trial · ends \(endText)"
        }
        if plan.interval == "monthly" {
            return plan.renew ? "Monthly plan · renews \(endText)" : "Monthly plan · ends \(endText)"
        }
        return plan.renew ? "Annual plan · renews \(endText)" : "Annual plan · ends \(endText)"
    }

    public static func formatApiError(op: String, code: Int) -> String {
        if code == 429 { return "Too many attempts. Please wait 5 minutes and try again." }
        if code == 403 { return "Access denied or session expired. Please sign in again." }
        if code == 400 && op == "login" {
            return "Incorrect username, email, phone, or password. Try again or tap Forgot password."
        }
        if code == 400 && op == "register" {
            return "That username, email, or phone is already registered or invalid."
        }
        if code == 400 && op == "requestRecovery" {
            return "Enter a valid username, email, or phone number to request a reset link."
        }
        return "Could not complete request (HTTP \(code)). Please try again."
    }

    public static func formatPendingAction(_ raw: String) -> String {
        switch raw.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() {
        case "unlock_parent_mode":
            return "Unlocking Parent Mode (waiting for phone check-in)"
        case "lock_kids_mode":
            return "Returning to Kid Mode (waiting for check-in)"
        case "locate_now":
            return "Requesting live GPS check-in"
        case "sync":
            return "Syncing schedules and settings"
        default:
            let cleaned = raw.replacingOccurrences(of: "_", with: " ").trimmingCharacters(in: .whitespacesAndNewlines)
            return cleaned.isEmpty ? "Pending update" : cleaned.prefix(1).uppercased() + cleaned.dropFirst()
        }
    }

    public static func parseHouseholdState(_ dict: [String: Any]) -> HouseholdState {
        if (dict["signedOut"] as? Bool) == true {
            return HouseholdState(
                user: "", role: "", accountEmail: "", accountPhone: "",
                timezone: "", timeFormat: "12h", revision: 0, available: false,
                plan: nil, profiles: [], children: [], phones: [],
                weeklyPolicies: [:], schoolZones: [:], schoolAlerts: [],
                pendingRequests: [], auditLog: [], latestLocations: [:],
                catalog: [:], iconDigests: [:], members: [],
                parentPinStatus: [:],
                lastPairingOffer: nil, lastInvitationCode: nil,
                lastInvitePhone: "", lastInviteEmail: "",
                rawDict: dict, signedOut: true
            )
        }

        let user = (dict["user"] as? String) ?? ""
        let role = (dict["role"] as? String) ?? "owner"
        let available = (dict["available"] as? Bool) ?? false
        let ownerDisplay = (dict["planOwner"] as? String) ?? user
        let planInfo: PlanInfo? = (dict["plan"] as? [String: Any]).map { p in
            PlanInfo(
                id: (p["id"] as? String) ?? "",
                kind: (dict["planKind"] as? String) ?? (p["kind"] as? String) ?? "trial",
                interval: (p["interval"] as? String) ?? "annual",
                end: int64Value(dict["planEnd"]) ?? int64Value(p["end"]) ?? 0,
                renew: (p["renew"] as? Bool) ?? false,
                available: available,
                ownerDisplay: ownerDisplay,
                source: (dict["planSource"] as? String) ?? (p["source"] as? String) ?? ""
            )
        }

        let cards = (dict["familyCards"] as? [String: [String: Any]]) ?? [:]
        let rulesDict = (dict["rules"] as? [String: [String: Any]]) ?? [:]
        let childrenDict = (dict["children"] as? [String: [String: Any]]) ?? [:]
        let children: [ChildProfile] = childrenDict.keys.sorted().map { name in
            let row = childrenDict[name] ?? [:]
            let card = cards["child:\(name)"] ?? [:]
            let rule = rulesDict[name] ?? [:]
            return ChildProfile(
                name: name,
                profile: (row["profile"] as? String) ?? "Older Kids",
                phoneNumber: (card["number"] as? String) ?? "",
                email: (card["email"] as? String) ?? "",
                address: (card["address"] as? String) ?? "",
                dns: (rule["dns"] as? String) ?? "",
                vpn: (rule["vpn"] as? String) ?? "",
                playStoreMode: (rule["playStoreMode"] as? String) ?? "quarantine"
            )
        }

        let phonesDict = (dict["phones"] as? [String: [String: Any]]) ?? [:]
        let phones: [PhoneSummary] = phonesDict.keys.sorted().map { devId in
            let row = phonesDict[devId] ?? [:]
            return PhoneSummary(
                id: devId,
                child: (row["child"] as? String) ?? "",
                confirmed: (row["confirmed"] as? Bool) ?? false,
                status: (row["status"] as? String) ?? "",
                model: (row["model"] as? String) ?? "",
                platform: ((row["platform"] as? String) == "ios") ? "ios" : "android",
                screenTimeAuth: (row["screenTimeAuth"] as? String) ?? "",
                last: int64Value(row["last"]) ?? 0,
                network: (row["network"] as? String) ?? "",
                isOwner: (row["isOwner"] as? Bool) ?? false,
                inParentMode: (row["inParentMode"] as? Bool) ?? false,
                managedKiosk: (row["managedKiosk"] as? Bool) ?? false,
                lockInterrupted: (row["lockInterrupted"] as? Bool) ?? false,
                hasPin: (row["hasPin"] as? Bool) ?? true,
                pinKind: (row["pinKind"] as? String) ?? "pin",
                activePolicy: (row["activePolicy"] as? String) ?? "",
                pendingActions: (row["pendingActions"] as? [String]) ?? [],
                installedApps: (row["installedApps"] as? [String: String]) ?? [:],
                quarantinedApps: (row["quarantinedApps"] as? [String: String]) ?? [:],
                locationAccess: (row["locationAccess"] as? String) ?? ""
            )
        }

        var weeklyPolicies: [String: [WeeklyPolicy]] = [:]
        if let wpDict = dict["weeklyPolicies"] as? [String: [[String: Any]]] {
            for (cName, arr) in wpDict {
                weeklyPolicies[cName] = arr.enumerated().map { idx, obj in
                    let wins = ((obj["windows"] as? [[String: Any]]) ?? []).compactMap { w -> WeeklyWindow? in
                        let days = (w["days"] as? [Int]) ?? []
                        guard !days.isEmpty else { return nil }
                        return WeeklyWindow(
                            days: days,
                            start: (w["start"] as? String) ?? "08:00",
                            end: (w["end"] as? String) ?? "15:00"
                        )
                    }
                    return WeeklyPolicy(
                        id: (obj["id"] as? String) ?? "pol-\(idx)",
                        name: (obj["name"] as? String) ?? "Policy",
                        color: (obj["color"] as? String) ?? "teal",
                        isDefault: (obj["isDefault"] as? Bool) ?? false,
                        apps: (obj["apps"] as? [String]) ?? [],
                        windows: wins
                    )
                }
            }
        }

        var schoolZones: [String: SchoolZone] = [:]
        if let szDict = dict["schoolZones"] as? [String: [String: Any]] {
            for (cName, z) in szDict {
                schoolZones[cName] = SchoolZone(
                    enabled: (z["enabled"] as? Bool) ?? false,
                    label: ((z["label"] as? String)?.isEmpty == false ? (z["label"] as! String) : "School"),
                    lat: doubleValue(z["lat"]) ?? 0,
                    lon: doubleValue(z["lon"]) ?? 0,
                    radiusMeters: max(100, min(2000, intValue(z["radiusMeters"]) ?? 250)),
                    graceMinutes: max(0, min(60, intValue(z["graceMinutes"]) ?? 10))
                )
            }
        }

        let schoolAlerts: [SchoolAlert] = ((dict["schoolAlerts"] as? [[String: Any]]) ?? []).compactMap { row in
            guard let id = row["id"] as? String, !id.isEmpty,
                  let child = row["child"] as? String, !child.isEmpty else { return nil }
            return SchoolAlert(
                id: id,
                child: child,
                device: (row["device"] as? String) ?? "",
                state: (row["state"] as? String) ?? "",
                schoolLabel: ((row["schoolLabel"] as? String)?.isEmpty == false ? (row["schoolLabel"] as! String) : "School"),
                triggeredAt: int64Value(row["triggeredAt"]) ?? 0,
                returnedAt: int64Value(row["returnedAt"]),
                lat: doubleValue(row["lat"]) ?? 0,
                lon: doubleValue(row["lon"]) ?? 0,
                distanceMeters: intValue(row["distanceMeters"]) ?? 0,
                dismissedBy: (row["dismissedBy"] as? String) ?? ""
            )
        }.sorted { $0.triggeredAt > $1.triggeredAt }

        var pendingItems: [PendingRequestItem] = []
        if let unlocks = dict["unlocks"] as? [String: [String: Any]] {
            for (id, row) in unlocks {
                pendingItems.append(PendingRequestItem(
                    id: id,
                    child: (row["child"] as? String) ?? "",
                    device: (row["device"] as? String) ?? "",
                    kind: "unlock",
                    state: "pending",
                    until: int64Value(row["until"]) ?? 0,
                    revision: nil,
                    minutes: intValue(row["minutes"]),
                    pkg: nil,
                    label: nil,
                    scope: nil
                ))
            }
        }
        if let reqs = dict["pendingRequests"] as? [String: [String: Any]] {
            for (id, row) in reqs where (row["state"] as? String) == "pending" {
                pendingItems.append(PendingRequestItem(
                    id: id,
                    child: (row["child"] as? String) ?? "",
                    device: (row["device"] as? String) ?? "",
                    kind: (row["kind"] as? String) ?? "",
                    state: "pending",
                    until: int64Value(row["until"]) ?? 0,
                    revision: int64Value(row["revision"]),
                    minutes: intValue(row["minutes"]),
                    pkg: row["package"] as? String,
                    label: row["label"] as? String,
                    scope: row["scope"] as? String
                ))
            }
        }
        pendingItems.sort { $0.until < $1.until }

        let auditLog: [AuditLogEntry] = ((dict["auditLog"] as? [[String: Any]]) ?? []).compactMap { row in
            guard let id = row["id"] as? String else { return nil }
            return AuditLogEntry(
                id: id,
                at: int64Value(row["at"]) ?? 0,
                event: (row["event"] as? String) ?? "",
                device: (row["device"] as? String) ?? "",
                child: (row["child"] as? String) ?? "",
                detail: (row["detail"] as? String) ?? "",
                lat: doubleValue(row["lat"]),
                lon: doubleValue(row["lon"])
            )
        }.reversed()

        var latestLocs: [String: ChildLocation] = [:]
        if let locDict = dict["latestLocations"] as? [String: [String: Any]] {
            for (cName, row) in locDict {
                guard let lat = doubleValue(row["lat"]),
                      let lon = doubleValue(row["lon"]),
                      let at = int64Value(row["at"]), at > 0 else { continue }
                latestLocs[cName] = ChildLocation(
                    child: cName,
                    device: (row["device"] as? String) ?? "",
                    model: (row["model"] as? String) ?? "",
                    atSec: at,
                    lat: lat,
                    lon: lon,
                    acc: intValue(row["acc"]) ?? 0,
                    speed: doubleValue(row["speed"]) ?? 0,
                    battery: intValue(row["battery"]) ?? -1
                )
            }
        }

        var catalog: [String: String] = (dict["catalog"] as? [String: String]) ?? [:]
        if let inst = dict["installedApps"] as? [String: [String: String]] {
            for (_, map) in inst {
                for (k, v) in map { catalog[k] = v }
            }
        }

        var iconDigests: [String: String] = (dict["iconDigests"] as? [String: String]) ?? [:]
        if iconDigests.isEmpty, let pkgs = dict["iconPackages"] as? [String] {
            for p in pkgs { iconDigests[p] = "" }
        }

        let details = (dict["memberDetails"] as? [String: [String: Any]]) ?? [:]
        let members: [FamilyMember] = ((dict["members"] as? [[Any]]) ?? []).compactMap { row in
            guard row.count >= 3, let mName = row[0] as? String, let mRole = row[1] as? String else { return nil }
            let exp = int64Value(row[2]) ?? 0
            let det = details[mName] ?? [:]
            return FamilyMember(
                name: mName,
                role: mRole,
                inviteExpires: exp,
                email: (det["email"] as? String) ?? "",
                phone: (det["phone"] as? String) ?? "",
                fullName: (det["fullName"] as? String) ?? ""
            )
        }

        var pairOffer: PairingOffer?
        if let action = dict["action"] as? [String: Any],
           let payload = action["payload"] as? String,
           let child = action["child"] as? String {
            pairOffer = PairingOffer(
                child: child,
                payload: payload,
                expiresAt: int64Value(action["expiresAt"]) ?? 0
            )
        }

        let invMeta = dict["inviteMeta"] as? [String: Any]
        var pinStatusMap: [String: ParentPinInfo] = [:]
        if let rawPins = dict["parentPinStatus"] as? [String: [String: Any]] {
            for (pName, obj) in rawPins where (obj["hasPin"] as? Bool) == true {
                pinStatusMap[pName] = ParentPinInfo(
                    hasPin: true,
                    pinKind: (obj["pinKind"] as? String) ?? "pin",
                    updatedAt: int64Value(obj["updatedAt"]) ?? 0
                )
            }
        }
        return HouseholdState(
            user: user,
            role: role,
            accountEmail: (dict["accountEmail"] as? String) ?? "",
            accountPhone: (dict["accountPhone"] as? String) ?? "",
            timezone: (dict["timezone"] as? String) ?? "",
            timeFormat: (dict["timeFormat"] as? String) ?? "12h",
            revision: int64Value(dict["revision"]) ?? 0,
            available: available,
            plan: planInfo,
            profiles: (dict["profiles"] as? [String]) ?? ["Young Kids", "Older Kids", "Teens"],
            children: children,
            phones: phones,
            weeklyPolicies: weeklyPolicies,
            schoolZones: schoolZones,
            schoolAlerts: schoolAlerts,
            pendingRequests: pendingItems,
            auditLog: auditLog,
            latestLocations: latestLocs,
            catalog: catalog,
            iconDigests: iconDigests,
            members: members,
            parentPinStatus: pinStatusMap,
            lastPairingOffer: pairOffer,
            lastInvitationCode: dict["invitation"] as? String,
            lastInvitePhone: (invMeta?["phone"] as? String) ?? "",
            lastInviteEmail: (invMeta?["email"] as? String) ?? "",
            rawDict: dict,
            signedOut: false
        )
    }

    public static func intValue(_ any: Any?) -> Int? {
        if let i = any as? Int { return i }
        if let n = any as? NSNumber { return n.intValue }
        if let s = any as? String { return Int(s) }
        return nil
    }

    public static func int64Value(_ any: Any?) -> Int64? {
        if let i = any as? Int64 { return i }
        if let i = any as? Int { return Int64(i) }
        if let n = any as? NSNumber { return n.int64Value }
        if let s = any as? String { return Int64(s) }
        return nil
    }

    public static func doubleValue(_ any: Any?) -> Double? {
        if let d = any as? Double { return d.isFinite ? d : nil }
        if let i = any as? Int { return Double(i) }
        if let n = any as? NSNumber {
            let v = n.doubleValue
            return v.isFinite ? v : nil
        }
        if let s = any as? String {
            guard let v = Double(s), v.isFinite else { return nil }
            return v
        }
        return nil
    }
}
