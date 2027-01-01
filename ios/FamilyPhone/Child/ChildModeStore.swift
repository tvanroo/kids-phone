import Foundation
import SwiftUI
import UIKit

@MainActor
public final class ChildModeStore: ObservableObject {
    @Published public private(set) var deviceId: String? = ChildKeychainStore.deviceId
    @Published public private(set) var confirmed: Bool = ChildKeychainStore.confirmed
    @Published public private(set) var confirmationCode: String?
    @Published public private(set) var childName: String = ChildKeychainStore.childName ?? ""
    @Published public private(set) var planOwner: String = ""
    @Published public private(set) var busy: Bool = false
    @Published public var banner: String?
    @Published public private(set) var lastSyncAt: Int64 = 0
    @Published public private(set) var revision: Int64 = 0
    @Published public private(set) var snapshot: ChildEnforcementSnapshot? = SharedChildStore.loadSnapshot()
    @Published public private(set) var pendingRequestLabel: String?
    @Published public private(set) var subscriptionEnded: Bool = false
    @Published public private(set) var endReason: String?
    @Published public private(set) var timeRequestsEnabled: Bool = true
    @Published public private(set) var unlockRequestsEnabled: Bool = true
    @Published public private(set) var onlineMinutes: Int = 15
    @Published public private(set) var failedPinAttempts: Int = 0
    @Published public private(set) var lockoutUntil: Int64 = 0

    public let locationManager = ChildLocationManager()
    public let screenTimeManager = ScreenTimeManager()

    public var onRoleCleared: (() -> Void)?

    private var pollTask: Task<Void, Never>?
    private var auditQueue: [ChildAuditEvent] = []
    private var ackedCommandIds: [String] = []
    private var activeRequestId: String?
    private var activeRequestKind: String?

    private let auditQueueKey = "child_audit_queue_v1"

    public init() {
        auditQueue = Self.loadAuditQueue(key: auditQueueKey)
        locationManager.onNewFix = { [weak self] _, forced in
            guard let self = self else { return }
            if forced || self.locationManager.bufferedCount >= 3 {
                Task { await self.syncNow(silent: true) }
            }
        }
        if confirmed {
            locationManager.startIfAuthorized()
            if let snap = snapshot {
                screenTimeManager.applyEnforcement(snapshot: snap)
            }
        }
    }

    public var isInParentMode: Bool {
        let nowSec = Int64(Date().timeIntervalSince1970)
        return (snapshot?.parentModeUntil ?? 0) > nowSec
    }

    public var parentModeRemainingSeconds: Int64 {
        let nowSec = Int64(Date().timeIntervalSince1970)
        return max(0, (snapshot?.parentModeUntil ?? 0) - nowSec)
    }

    public var activePolicy: SharedWeeklyPolicy? {
        guard let snap = snapshot else { return nil }
        let tz = TimeZone(identifier: snap.timeZoneId) ?? .current
        return ChildPolicyScheduler.activePolicy(policies: snap.weeklyPolicies, at: Date(), timeZone: tz)
    }

    public var nextTransition: Date? {
        guard let snap = snapshot else { return nil }
        let tz = TimeZone(identifier: snap.timeZoneId) ?? .current
        return ChildPolicyScheduler.nextTransitionDate(policies: snap.weeklyPolicies, after: Date(), timeZone: tz)
    }

    public var hasLocalPin: Bool {
        ChildKeychainStore.hasRecoveryPasscode
    }

    public var syncedParentPinNames: [String] {
        ChildKeychainStore.parentPins.map(\.parent)
    }

    // MARK: - Polling

    public func startPolling() {
        pollTask?.cancel()
        pollTask = Task { [weak self] in
            while !Task.isCancelled {
                guard let self = self else { return }
                let intervalNs: UInt64 = (!self.confirmed || self.activeRequestId != nil)
                    ? 5_000_000_000
                    : 15_000_000_000
                try? await Task.sleep(nanoseconds: intervalNs)
                guard !Task.isCancelled, self.deviceId != nil else { continue }
                await self.syncNow(silent: true)
            }
        }
    }

    public func stopPolling() {
        pollTask?.cancel()
        pollTask = nil
    }

    // MARK: - Pairing / Enrollment

    public func enroll(from rawPayload: String) async -> Bool {
        guard let parsed = ChildSyncAPI.parsePairingPayload(rawPayload) else {
            banner = "That pairing code doesn't look valid. Scan the QR code from your parent's phone or paste the full code."
            return false
        }
        busy = true
        banner = nil
        defer { busy = false }

        let newDeviceId = ChildKeychainStore.generateHexBytes(byteCount: 16)
        let newProof = ChildKeychainStore.generateHexBytes(byteCount: 32)
        do {
            let reply = try await ChildSyncAPI.shared.enroll(
                origin: parsed.host,
                deviceId: newDeviceId,
                proof: newProof,
                ticket: parsed.ticket,
                deviceModel: Self.deviceModelName()
            )
            ChildKeychainStore.deviceId = newDeviceId
            ChildKeychainStore.deviceProof = newProof
            ChildKeychainStore.serverOrigin = parsed.host
            ChildKeychainStore.confirmed = false
            self.deviceId = newDeviceId
            self.confirmed = false
            self.confirmationCode = reply.confirmation
            startPolling()
            return true
        } catch {
            banner = error.localizedDescription
            return false
        }
    }

    public func renewConfirmation() async {
        guard let id = deviceId, let proof = ChildKeychainStore.deviceProof else { return }
        busy = true
        defer { busy = false }
        do {
            let reply = try await ChildSyncAPI.shared.renewConfirmation(
                origin: ChildKeychainStore.serverOrigin,
                deviceId: id,
                proof: proof
            )
            if let code = reply.confirmation {
                confirmationCode = code
                banner = "New confirmation code generated."
            }
        } catch {
            banner = error.localizedDescription
        }
    }

    // MARK: - Sync Loop

    public func syncNow(silent: Bool = true, requestKind: String? = nil) async {
        guard let id = deviceId, let proof = ChildKeychainStore.deviceProof else { return }
        if let kind = requestKind {
            activeRequestId = ChildKeychainStore.generateHexBytes(byteCount: 16)
            activeRequestKind = kind
            pendingRequestLabel = kind == "time" ? "Asking parent for +15 min…" : "Asking parent for Parent Mode…"
        } else if !silent && busy {
            return
        }

        // Drain any shield button request recorded while the app was backgrounded.
        if activeRequestId == nil, let shieldReq = SharedChildStore.consumePendingShieldRequest() {
            activeRequestId = ChildKeychainStore.generateHexBytes(byteCount: 16)
            activeRequestKind = "time"
            pendingRequestLabel = "Asking parent for +15 min (\(shieldReq.contextLabel))…"
        }

        if !silent { busy = true }
        defer { if !silent { busy = false } }

        screenTimeManager.refreshStatus()
        locationManager.refreshStatus()

        let nowSec = Int64(Date().timeIntervalSince1970)
        let pendingTuple: (String, String)? = {
            if let rid = activeRequestId, let rkind = activeRequestKind {
                return (rid, rkind)
            }
            return nil
        }()

        let statusDict: [String: Any] = [
            "revision": revision,
            "managed": screenTimeManager.isAuthorized,
            "parent": isInParentMode,
            "locationAccess": locationManager.authorizationState,
        ]

        let policyName = activePolicy?.name ?? snapshot?.activePolicyName ?? "Everyday"
        let pinKind = ChildKeychainStore.anyParentUsesPassword ? "password" : "pin"

        do {
            let reply = try await ChildSyncAPI.shared.sync(
                origin: ChildKeychainStore.serverOrigin,
                deviceId: id,
                proof: proof,
                deviceModel: Self.deviceModelName(),
                screenTimeAuth: screenTimeManager.authStatus,
                screenTimeMode: screenTimeManager.authMode,
                hasPin: ChildKeychainStore.hasRecoveryPasscode,
                pinKind: pinKind,
                activePolicyName: policyName,
                status: statusDict,
                locationPoints: locationManager.buffer.batch(),
                auditEvents: auditQueue,
                ackedDeviceCommands: ackedCommandIds,
                pendingRequest: pendingTuple
            )
            applySyncReply(reply, nowSec: nowSec)
        } catch {
            if !silent {
                banner = error.localizedDescription
            }
        }
    }

    private func applySyncReply(_ reply: ChildSyncReply, nowSec: Int64) {
        if reply.subscriptionEnded {
            subscriptionEnded = true
            endReason = reply.endReason
            var snap = snapshot ?? ChildEnforcementSnapshot(
                childName: childName,
                deviceId: deviceId ?? "",
                activePolicyId: "everyday",
                activePolicyName: "Everyday",
                activePolicyColor: "teal"
            )
            snap.subscriptionEnded = true
            snapshot = snap
            SharedChildStore.saveSnapshot(snap)
            screenTimeManager.clearAll()
            banner = "Household plan ended — restrictions have been released."
            return
        }

        if reply.pending {
            if let code = reply.confirmation {
                confirmationCode = code
            }
            return
        }

        if !confirmed {
            confirmed = true
            confirmationCode = nil
            ChildKeychainStore.confirmed = true
            locationManager.startIfAuthorized()
            banner = "Connected to your family household!"
        }

        subscriptionEnded = false
        endReason = nil
        lastSyncAt = nowSec

        if let name = reply.childName, !name.isEmpty {
            childName = name
            ChildKeychainStore.childName = name
        }
        if let owner = reply.planOwner, !owner.isEmpty {
            planOwner = owner
        }
        if let rev = reply.revision {
            revision = rev
        }
        if let syncedPins = reply.parentPins {
            ChildKeychainStore.parentPins = syncedPins
            if !syncedPins.isEmpty {
                ChildKeychainStore.recoverySalt = nil
                ChildKeychainStore.recoveryVerifier = nil
                ChildKeychainStore.recoveryIsPassword = false
            }
        }
        if let mins = reply.onlineMinutes, mins > 0 {
            onlineMinutes = mins
        }
        timeRequestsEnabled = reply.timeRequestsEnabled
        unlockRequestsEnabled = reply.unlockRequestsEnabled

        if reply.ackedLocationAt > 0 {
            locationManager.buffer.prune(upToAckedAt: reply.ackedLocationAt)
            locationManager.refreshStatus()
        }
        if !reply.ackedAuditIds.isEmpty {
            let ackSet = Set(reply.ackedAuditIds)
            auditQueue.removeAll { ackSet.contains($0.id) }
            Self.saveAuditQueue(auditQueue, key: auditQueueKey)
        }
        ackedCommandIds.removeAll()

        var snap = snapshot ?? ChildEnforcementSnapshot(
            childName: childName,
            deviceId: deviceId ?? "",
            activePolicyId: "everyday",
            activePolicyName: "Everyday",
            activePolicyColor: "teal"
        )
        snap.childName = childName
        snap.deviceId = deviceId ?? ""
        snap.subscriptionEnded = false
        if !reply.weeklyPolicies.isEmpty {
            snap.weeklyPolicies = reply.weeklyPolicies
        }
        if let dnsHost = reply.dnsHost {
            snap.webAutoFilterEnabled = !dnsHost.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        }

        if let grant = reply.timeGrant, grant.until > nowSec {
            snap.extraTimeUntil = max(snap.extraTimeUntil, grant.until)
        }

        if let dec = reply.decision {
            switch dec.state {
            case "approved":
                if dec.kind == "unlock" {
                    snap.parentModeUntil = max(snap.parentModeUntil, dec.until)
                    banner = "Parent Mode unlocked for \(dec.minutes) minutes."
                } else {
                    snap.extraTimeUntil = max(snap.extraTimeUntil, dec.until)
                    banner = "Parent approved +\(dec.minutes) minutes!"
                }
                activeRequestId = nil
                activeRequestKind = nil
                pendingRequestLabel = nil
            case "denied", "expired", "disabled":
                banner = dec.state == "denied"
                    ? "Your parent declined the request."
                    : "That request expired or is turned off."
                activeRequestId = nil
                activeRequestKind = nil
                pendingRequestLabel = nil
            default:
                break
            }
        }

        // Handle remote parent commands
        for cmd in reply.deviceCommands {
            ackedCommandIds.append(cmd.id)
            switch cmd.kind {
            case "unlock_parent_mode":
                let mins = cmd.minutes ?? 15
                snap.parentModeUntil = cmd.expiresAt ?? (nowSec + Int64(mins * 60))
                banner = "Parent unlocked this iPhone for \(mins) minutes."
            case "lock_kids_mode":
                snap.parentModeUntil = 0
                snap.extraTimeUntil = 0
                enqueueAudit(event: "parent_mode_ended", detail: "locked remotely by parent")
                banner = "Kids Mode is active again."
            case "release_kiosk":
                snap.parentModeUntil = nowSec + 3600
                enqueueAudit(event: "kiosk_released", detail: "paused remotely by parent")
            case "set_recovery_pin":
                if let salt = cmd.salt, !salt.isEmpty,
                   let verifier = cmd.verifier, !verifier.isEmpty {
                    ChildKeychainStore.recoverySalt = salt
                    ChildKeychainStore.recoveryVerifier = verifier
                    ChildKeychainStore.recoveryIsPassword = cmd.isPassword
                }
            case "locate_now":
                locationManager.requestImmediateFix()
            default:
                break
            }
        }

        let tz = TimeZone(identifier: snap.timeZoneId) ?? .current
        if let active = ChildPolicyScheduler.activePolicy(policies: snap.weeklyPolicies, at: Date(), timeZone: tz) {
            snap.activePolicyId = active.id
            snap.activePolicyName = active.name
            snap.activePolicyColor = active.color
        }

        snapshot = snap
        SharedChildStore.saveSnapshot(snap)
        screenTimeManager.registerSchedules(from: snap.weeklyPolicies, timeZone: tz)
        screenTimeManager.applyEnforcement(snapshot: snap)
    }

    // MARK: - Child Actions

    public func requestExtraTime() async {
        await syncNow(silent: false, requestKind: "time")
    }

    public func requestParentUnlock() async {
        await syncNow(silent: false, requestKind: "unlock")
    }

    // MARK: - Parent Offline Controls

    public func unlockOfflineWithPinAsync(candidateCode: String, minutes: Int = 15) async -> (ok: Bool, error: String?) {
        let nowSec = Int64(Date().timeIntervalSince1970)
        guard nowSec >= lockoutUntil else {
            let msg = "Too many attempts. Wait \(lockoutUntil - nowSec)s before trying again."
            banner = msg
            return (false, msg)
        }
        let creds = ChildKeychainStore.parentPins
        let trimmed = candidateCode.trimmingCharacters(in: .whitespacesAndNewlines)
        if !creds.isEmpty {
            let matchedParent = await Task.detached(priority: .userInitiated) {
                RecoveryPinVerifier.matchParent(candidateCode: trimmed, credentials: creds)
            }.value
            return applyUnlockVerificationResult(
                ok: matchedParent != nil,
                matchedParent: matchedParent,
                minutes: minutes,
                nowSec: Int64(Date().timeIntervalSince1970)
            )
        }
        guard let salt = ChildKeychainStore.recoverySalt,
              let verifier = ChildKeychainStore.recoveryVerifier else {
            return (false, "No Parent Unlock PIN is set yet. Set yours in the Parent App under Settings → Account & Sign-In.")
        }
        let ok = await Task.detached(priority: .userInitiated) {
            RecoveryPinVerifier.verify(
                candidateCode: trimmed,
                salt: salt,
                expectedBase64: verifier
            )
        }.value
        return applyUnlockVerificationResult(ok: ok, matchedParent: nil, minutes: minutes, nowSec: Int64(Date().timeIntervalSince1970))
    }

    public func unlockOfflineWithPin(candidateCode: String, minutes: Int = 15) -> Bool {
        let nowSec = Int64(Date().timeIntervalSince1970)
        guard nowSec >= lockoutUntil else {
            banner = "Too many attempts. Wait \(lockoutUntil - nowSec)s before trying again."
            return false
        }
        let creds = ChildKeychainStore.parentPins
        let trimmed = candidateCode.trimmingCharacters(in: .whitespacesAndNewlines)
        if !creds.isEmpty {
            let matched = RecoveryPinVerifier.matchParent(candidateCode: trimmed, credentials: creds)
            return applyUnlockVerificationResult(ok: matched != nil, matchedParent: matched, minutes: minutes, nowSec: nowSec).ok
        }
        guard let salt = ChildKeychainStore.recoverySalt,
              let verifier = ChildKeychainStore.recoveryVerifier else {
            return false
        }
        let ok = RecoveryPinVerifier.verify(
            candidateCode: trimmed,
            salt: salt,
            expectedBase64: verifier
        )
        return applyUnlockVerificationResult(ok: ok, matchedParent: nil, minutes: minutes, nowSec: nowSec).ok
    }

    private func applyUnlockVerificationResult(ok: Bool, matchedParent: String?, minutes: Int, nowSec: Int64) -> (ok: Bool, error: String?) {
        if ok {
            failedPinAttempts = 0
            lockoutUntil = 0
            var snap = snapshot ?? ChildEnforcementSnapshot(
                childName: childName,
                deviceId: deviceId ?? "",
                activePolicyId: "everyday",
                activePolicyName: "Everyday",
                activePolicyColor: "teal"
            )
            snap.parentModeUntil = nowSec + Int64(max(1, min(120, minutes)) * 60)
            snapshot = snap
            SharedChildStore.saveSnapshot(snap)
            screenTimeManager.applyEnforcement(snapshot: snap)
            let detail = matchedParent.map { "\(minutes)m offline unlock by \($0)" } ?? "\(minutes)m offline unlock"
            enqueueAudit(event: "offline_unlock_success", detail: detail)
            if let p = matchedParent {
                banner = "Unlocked by \(p) for \(minutes)m."
            }
            Task { await syncNow(silent: true) }
            return (true, nil)
        } else {
            failedPinAttempts += 1
            enqueueAudit(event: "offline_unlock_failed", detail: "attempt \(failedPinAttempts)")
            let msg: String
            if failedPinAttempts >= 5 {
                lockoutUntil = nowSec + 60
                failedPinAttempts = 0
                msg = "Locked for 60 seconds after 5 incorrect attempts."
                banner = msg
            } else {
                msg = "Incorrect Parent Unlock PIN."
            }
            Task { await syncNow(silent: true) }
            return (false, msg)
        }
    }

    public func setLocalRecoveryPasscode(_ passcode: String, isPassword: Bool) -> Bool {
        let trimmed = passcode.trimmingCharacters(in: .whitespacesAndNewlines)
        guard trimmed.count >= 4 else { return false }
        let salt = ChildKeychainStore.generateHexBytes(byteCount: 16)
        guard let verifier = RecoveryPinVerifier.deriveKeyBase64(candidateCode: trimmed, salt: salt) else {
            return false
        }
        ChildKeychainStore.recoverySalt = salt
        ChildKeychainStore.recoveryVerifier = verifier
        ChildKeychainStore.recoveryIsPassword = isPassword
        enqueueAudit(event: "recovery_pin_updated", detail: "updated locally on iPhone")
        banner = "Parent Unlock PIN saved."
        Task { await syncNow(silent: true) }
        return true
    }

    public func lockKidsModeNow() {
        var snap = snapshot ?? ChildEnforcementSnapshot(
            childName: childName,
            deviceId: deviceId ?? "",
            activePolicyId: "everyday",
            activePolicyName: "Everyday",
            activePolicyColor: "teal"
        )
        snap.parentModeUntil = 0
        snap.extraTimeUntil = 0
        snapshot = snap
        SharedChildStore.saveSnapshot(snap)
        screenTimeManager.applyEnforcement(snapshot: snap)
        enqueueAudit(event: "parent_mode_ended", detail: "locked locally on iPhone")
        banner = "Kids Mode is active."
        Task { await syncNow(silent: true) }
    }

    public func updateSafeguards(
        denyAppRemoval: Bool? = nil,
        denyAppInstallation: Bool? = nil,
        denyInAppPurchases: Bool? = nil,
        webAutoFilterEnabled: Bool? = nil
    ) {
        var snap = snapshot ?? ChildEnforcementSnapshot(
            childName: childName,
            deviceId: deviceId ?? "",
            activePolicyId: "everyday",
            activePolicyName: "Everyday",
            activePolicyColor: "teal"
        )
        if let v = denyAppRemoval { snap.denyAppRemoval = v }
        if let v = denyAppInstallation { snap.denyAppInstallation = v }
        if let v = denyInAppPurchases { snap.denyInAppPurchases = v }
        if let v = webAutoFilterEnabled { snap.webAutoFilterEnabled = v }
        snapshot = snap
        SharedChildStore.saveSnapshot(snap)
        screenTimeManager.applyEnforcement(snapshot: snap)
    }

    public func updateSnapshot(_ updated: ChildEnforcementSnapshot) {
        snapshot = updated
        SharedChildStore.saveSnapshot(updated)
        screenTimeManager.applyEnforcement(snapshot: updated)
    }

    public func recordScreenTimeAuthResult(approved: Bool, mode: String) {
        enqueueAudit(
            event: approved ? "screen_time_authorized" : "screen_time_revoked",
            detail: mode
        )
        if approved, let snap = snapshot {
            let tz = TimeZone(identifier: snap.timeZoneId) ?? .current
            screenTimeManager.registerSchedules(from: snap.weeklyPolicies, timeZone: tz)
            screenTimeManager.applyEnforcement(snapshot: snap)
        }
        Task { await syncNow(silent: true) }
    }

    public func unpairAndExitChildMode() {
        stopPolling()
        screenTimeManager.clearAll()
        locationManager.stopTracking()
        locationManager.buffer.clear()
        ChildKeychainStore.clearChildCredentials()
        auditQueue.removeAll()
        UserDefaults.standard.removeObject(forKey: auditQueueKey)
        DeviceRoleStore.setRole(nil)
        deviceId = nil
        confirmed = false
        confirmationCode = nil
        childName = ""
        snapshot = nil
        banner = nil
        onRoleCleared?()
    }

    // MARK: - Audit Queue

    private func enqueueAudit(event: String, detail: String) {
        let nowSec = Int64(Date().timeIntervalSince1970)
        let loc = locationManager.lastLocation
        let item = ChildAuditEvent(
            id: "ios-\(ChildKeychainStore.generateHexBytes(byteCount: 6))",
            at: nowSec,
            event: event,
            detail: detail,
            lat: loc?.lat,
            lon: loc?.lon
        )
        auditQueue.append(item)
        if auditQueue.count > 100 {
            auditQueue.removeFirst(auditQueue.count - 100)
        }
        Self.saveAuditQueue(auditQueue, key: auditQueueKey)
    }

    private static func loadAuditQueue(key: String) -> [ChildAuditEvent] {
        guard let data = UserDefaults.standard.data(forKey: key),
              let items = try? JSONDecoder().decode([ChildAuditEvent].self, from: data) else {
            return []
        }
        return items
    }

    private static func saveAuditQueue(_ items: [ChildAuditEvent], key: String) {
        if let data = try? JSONEncoder().encode(items) {
            UserDefaults.standard.set(data, forKey: key)
        }
    }

    private static func deviceModelName() -> String {
        let raw = UIDevice.current.model.trimmingCharacters(in: .whitespacesAndNewlines)
        return raw.isEmpty ? "iPhone" : raw
    }
}
