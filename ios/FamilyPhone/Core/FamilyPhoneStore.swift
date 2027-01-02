import Foundation
import SwiftUI

@MainActor
public final class FamilyPhoneStore: ObservableObject {
    @Published public var state: HouseholdState?
    @Published public var signedIn: Bool = KeychainStore.sessionToken != nil
    @Published public var busy: Bool = false
    @Published public var banner: String?
    @Published public var selectedTab: Int = 0
    @Published public var mapFocusChild: String?
    @Published public var pairingOffer: PairingOffer?
    @Published public var lastInviteCode: String?

    public var onStateUpdated: ((HouseholdState) -> Void)?
    private var pollTask: Task<Void, Never>?

    public init() {}

    public func startPolling() {
        pollTask?.cancel()
        pollTask = Task { [weak self] in
            while !Task.isCancelled {
                try? await Task.sleep(nanoseconds: 15_000_000_000)
                guard let self = self, self.signedIn, !self.busy else { continue }
                await self.refresh(silent: true)
            }
        }
    }

    public func stopPolling() {
        pollTask?.cancel()
        pollTask = nil
    }

    private func apply(_ next: HouseholdState, message: String? = nil) {
        if next.signedOut {
            state = nil
            signedIn = false
            stopPolling()
            banner = "Please sign in again."
            return
        }
        state = next
        signedIn = KeychainStore.sessionToken != nil
        if let offer = next.lastPairingOffer {
            pairingOffer = offer
        }
        if let inv = next.lastInvitationCode, !inv.isEmpty {
            lastInviteCode = inv
        }
        if let msg = message, !msg.isEmpty {
            banner = msg
        }
        onStateUpdated?(next)
    }

    private func perform(_ message: String? = nil, _ op: () async throws -> HouseholdState) async -> Bool {
        busy = true
        defer { busy = false }
        do {
            let next = try await op()
            apply(next, message: message)
            return true
        } catch {
            banner = error.localizedDescription
            return false
        }
    }

    public func openLiveMap(for child: String) {
        mapFocusChild = child
        selectedTab = 1
        Task { await refresh(silent: true) }
    }

    public func login(identifier: String, phrase: String) async {
        let ok = await perform(nil) { try await FamilyPhoneAPI.shared.login(identifier: identifier, phrase: phrase) }
        if ok { startPolling() }
    }

    public func register(name: String, phrase: String, email: String, phone: String) async {
        let ok = await perform("14-day free trial started.") {
            try await FamilyPhoneAPI.shared.register(name: name, phrase: phrase, email: email, phone: phone)
        }
        if ok { startPolling() }
    }

    public func join(identifier: String, phrase: String, code: String) async {
        let ok = await perform("Joined family.") {
            try await FamilyPhoneAPI.shared.join(identifier: identifier, phrase: phrase, code: code)
        }
        if ok { startPolling() }
    }

    public func requestRecovery(identifier: String) async {
        busy = true
        defer { busy = false }
        do {
            try await FamilyPhoneAPI.shared.requestRecovery(identifier: identifier)
            banner = "If an account email is on file, a reset link has been sent."
        } catch {
            banner = error.localizedDescription
        }
    }

    public func refresh(silent: Bool = false) async {
        guard signedIn else { return }
        do {
            let next = try await FamilyPhoneAPI.shared.read()
            apply(next)
        } catch {
            if !silent {
                banner = error.localizedDescription
            }
        }
    }

    public func logout() async {
        stopPolling()
        await FamilyPhoneAPI.shared.logout()
        state = nil
        signedIn = false
        pairingOffer = nil
        lastInviteCode = nil
        selectedTab = 0
        banner = nil
    }

    public func addChild(name: String, profile: String, copyFrom: String? = nil, phone: String = "", email: String = "", address: String = "") async -> Bool {
        var extra: [String: Any] = ["name": name, "profile": profile]
        if let cf = copyFrom, !cf.isEmpty { extra["copyFrom"] = cf }
        if !phone.isEmpty { extra["number"] = phone }
        if !email.isEmpty { extra["email"] = email }
        if !address.isEmpty { extra["address"] = address }
        return await perform("Added \(name).") {
            try await FamilyPhoneAPI.shared.call(op: "child", state: state, extra: extra)
        }
    }

    public func editChild(oldName: String, newName: String, profile: String, phone: String, email: String, address: String) async -> Bool {
        let extra: [String: Any] = [
            "child": oldName,
            "name": newName,
            "profile": profile,
            "number": phone,
            "email": email,
            "address": address,
        ]
        return await perform("Updated \(newName).") {
            try await FamilyPhoneAPI.shared.call(op: "editChild", state: state, extra: extra)
        }
    }

    public func deleteChild(name: String) async -> Bool {
        await perform("Removed \(name).") {
            try await FamilyPhoneAPI.shared.call(op: "deleteChild", state: state, extra: ["child": name])
        }
    }

    public func pairChild(_ child: String) async -> Bool {
        await perform("Pairing code ready.") {
            try await FamilyPhoneAPI.shared.call(op: "pair", state: state, extra: ["child": child])
        }
    }

    public func confirmDevice(_ deviceId: String, code: String) async -> Bool {
        let ok = await perform("Phone connected.") {
            try await FamilyPhoneAPI.shared.call(op: "confirm", state: state, extra: ["device": deviceId, "confirmation": code])
        }
        if ok { pairingOffer = nil }
        return ok
    }

    public func revokeDevice(_ deviceId: String) async -> Bool {
        await perform("Phone disconnected.") {
            try await FamilyPhoneAPI.shared.call(op: "revoke", state: state, extra: ["device": deviceId])
        }
    }

    public func savePolicyAndZone(
        child: String,
        policies: [WeeklyPolicy],
        editedPolicyId: String? = nil,
        deletedPolicyName: String? = nil,
        alsoApplyTo: [String] = [],
        schoolZone: SchoolZone? = nil
    ) async -> Bool {
        busy = true
        defer { busy = false }
        let serialized: [[String: Any]] = policies.map { pol in
            let wins: [[String: Any]] = pol.windows.map { w in
                ["days": w.days.sorted(), "start": w.start, "end": w.end]
            }
            return [
                "id": pol.id,
                "name": pol.name,
                "color": pol.color,
                "isDefault": pol.isDefault,
                "apps": pol.apps,
                "windows": wins,
            ]
        }
        var extra: [String: Any] = ["child": child, "policies": serialized]
        if !alsoApplyTo.isEmpty {
            extra["alsoApplyTo"] = alsoApplyTo
            if let eid = editedPolicyId { extra["editedPolicyId"] = eid }
            if let dname = deletedPolicyName { extra["deletedPolicyName"] = dname }
        }
        do {
            var next = try await FamilyPhoneAPI.shared.call(op: "saveWeeklyPolicies", state: state, extra: extra)
            if let zone = schoolZone {
                next = try await FamilyPhoneAPI.shared.call(op: "setSchoolZone", state: next, extra: [
                    "child": child,
                    "enabled": zone.enabled,
                    "label": zone.label,
                    "lat": zone.lat,
                    "lon": zone.lon,
                    "radiusMeters": zone.radiusMeters,
                    "graceMinutes": zone.graceMinutes,
                ])
            }
            apply(next, message: "Saved schedule.")
            return true
        } catch {
            banner = error.localizedDescription
            return false
        }
    }

    public func dismissSchoolAlert(_ alertId: String) async {
        _ = await perform("School alert dismissed.") {
            try await FamilyPhoneAPI.shared.dismissSchoolAlert(alertId: alertId, state: state)
        }
    }

    public func locateNow(child: String?) async {
        var extra: [String: Any] = [:]
        if let child = child, !child.isEmpty { extra["child"] = child }
        _ = await perform("Live GPS check-in requested.") {
            try await FamilyPhoneAPI.shared.call(op: "locateNow", state: state, extra: extra)
        }
    }

    public func setPlayStoreMode(child: String, quarantine: Bool) async {
        _ = await perform(quarantine ? "New apps stay blocked until you approve them." : "Play Store blocked in Kid Mode.") {
            try await FamilyPhoneAPI.shared.call(op: "rules", state: state, extra: [
                "child": child,
                "changes": ["playStoreMode": quarantine ? "quarantine" : "blocked"],
            ])
        }
    }

    public func setNetwork(child: String, inherit: Bool, dns: String, vpn: String) async -> Bool {
        var extra: [String: Any] = ["child": child]
        if inherit {
            extra["inherit"] = true
        } else {
            extra["dns"] = dns
            extra["vpn"] = vpn
        }
        return await perform("Web Filter updated.") {
            try await FamilyPhoneAPI.shared.call(op: "network", state: state, extra: extra)
        }
    }

    public func copyChildSettings(source: String, targets: [String], includePolicies: Bool, includeApps: Bool, includeSafety: Bool) async -> Bool {
        await perform("Copied \(source)'s settings to \(targets.joined(separator: ", ")).") {
            try await FamilyPhoneAPI.shared.call(op: "copyChildSettings", state: state, extra: [
                "sourceChild": source,
                "targetChildren": targets,
                "includePolicies": includePolicies,
                "includeApps": includeApps,
                "includeSafety": includeSafety,
            ])
        }
    }

    public func sendDeviceCommand(child: String, device: String, command: String, extraFields: [String: Any] = [:]) async -> Bool {
        var extra = extraFields
        extra["child"] = child
        extra["device"] = device
        extra["command"] = command
        let message: String
        switch command {
        case "unlock_parent_mode":
            let mins = (extraFields["minutes"] as? Int) ?? 15
            message = "Parent Mode unlock queued (\(mins) min) — waiting for phone check-in."
        case "lock_kids_mode":
            message = "Return to Kid Mode queued — waiting for check-in."
        default:
            message = "Command queued for next phone check-in."
        }
        return await perform(message) {
            try await FamilyPhoneAPI.shared.call(op: "deviceCommand", state: state, extra: extra)
        }
    }

    public func decideRequest(_ item: PendingRequestItem, approve: Bool, phrase: String = "") async {
        if item.kind == "quarantine", let pkg = item.pkg {
            _ = await perform(approve ? "App approved." : "App uninstall requested.") {
                try await FamilyPhoneAPI.shared.call(op: "quarantineDecision", state: state, extra: [
                    "child": item.child,
                    "device": item.device,
                    "package": pkg,
                    "decision": approve ? "approve" : "uninstall",
                ])
            }
            return
        }
        if item.kind == "unlock" {
            var extra: [String: Any] = [
                "request": item.id,
                "device": item.device,
                "child": item.child,
                "until": item.until,
                "minutes": item.minutes ?? 15,
                "approve": approve,
            ]
            if approve { extra["phrase"] = phrase }
            _ = await perform(approve ? "Parent Mode approved." : "Request declined.") {
                try await FamilyPhoneAPI.shared.call(op: "parentAccess", state: state, extra: extra)
            }
            return
        }
        let op = item.kind == "schedule" ? "scheduleDecision" : "requestDecision"
        var extra: [String: Any] = [
            "request": item.id,
            "device": item.device,
            "child": item.child,
            "until": item.until,
            "approve": approve,
        ]
        if let rev = item.revision { extra["revision"] = rev }
        if let mins = item.minutes { extra["minutes"] = mins }
        if item.kind != "schedule" { extra["kind"] = item.kind }
        if let scope = item.scope { extra["scope"] = scope }
        _ = await perform(approve ? "Approved." : "Declined.") {
            try await FamilyPhoneAPI.shared.call(op: op, state: state, extra: extra)
        }
    }

    public func updatePreferences(timezone: String, timeFormat: String) async -> Bool {
        await perform("Preferences saved.") {
            try await FamilyPhoneAPI.shared.call(op: "preferences", state: state, extra: [
                "timezone": timezone,
                "timeFormat": timeFormat,
            ])
        }
    }

    public func updateAccountContact(email: String, phone: String) async -> Bool {
        await perform("Account contact updated.") {
            try await FamilyPhoneAPI.shared.call(op: "setAccountContact", state: state, extra: [
                "email": email,
                "phone": phone,
            ])
        }
    }

    public func setParentPin(value: String, isPassword: Bool, phrase: String) async -> Bool {
        await perform("Backup PIN saved. It works even without internet on all connected kids' phones.") {
            try await FamilyPhoneAPI.shared.call(op: "setParentPin", state: state, extra: [
                "value": value,
                "isPassword": isPassword,
                "phrase": phrase,
            ])
        }
    }

    public func clearParentPin(phrase: String) async -> Bool {
        await perform("Backup PIN removed.") {
            try await FamilyPhoneAPI.shared.call(op: "setParentPin", state: state, extra: [
                "clear": true,
                "phrase": phrase,
            ])
        }
    }

    public func inviteMember(role: String, fullName: String, email: String, phone: String) async -> Bool {
        var extra: [String: Any] = ["role": role]
        if !fullName.isEmpty { extra["fullName"] = fullName }
        if !email.isEmpty { extra["email"] = email }
        if !phone.isEmpty { extra["phone"] = phone }
        return await perform("Invitation created.") {
            try await FamilyPhoneAPI.shared.call(op: "invite", state: state, extra: extra)
        }
    }

    public func removeMember(name: String) async -> Bool {
        await perform("Removed \(name).") {
            try await FamilyPhoneAPI.shared.call(op: "remove", state: state, extra: ["name": name])
        }
    }

    public func eraseAccount(phrase: String) async -> Bool {
        let ok = await perform(nil) {
            try await FamilyPhoneAPI.shared.call(op: "erase", state: state, extra: ["phrase": phrase])
        }
        if ok {
            KeychainStore.clearSession()
            state = nil
            signedIn = false
        }
        return ok
    }
}
