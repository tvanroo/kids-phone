import Foundation

// MARK: - Child Sync Models

public struct ChildPairingPayload: Equatable, Sendable {
    public let host: String
    public let ticket: String

    public init(host: String, ticket: String) {
        self.host = host
        self.ticket = ticket
    }
}

public struct ChildLocationSample: Codable, Equatable, Sendable {
    public let at: Int64
    public let lat: Double
    public let lon: Double
    public let acc: Int
    public let speed: Double
    public let battery: Int

    public init(at: Int64, lat: Double, lon: Double, acc: Int, speed: Double, battery: Int) {
        self.at = at
        self.lat = lat
        self.lon = lon
        self.acc = acc
        self.speed = speed
        self.battery = battery
    }

    public func toDictionary() -> [String: Any] {
        [
            "at": at,
            "lat": lat,
            "lon": lon,
            "acc": acc,
            "speed": speed,
            "battery": battery,
        ]
    }
}

public struct ChildAuditEvent: Codable, Equatable, Sendable {
    public let id: String
    public let at: Int64
    public let event: String
    public let detail: String
    public let lat: Double?
    public let lon: Double?

    public init(
        id: String,
        at: Int64,
        event: String,
        detail: String = "",
        lat: Double? = nil,
        lon: Double? = nil
    ) {
        self.id = id
        self.at = at
        self.event = event
        self.detail = String(detail.prefix(160))
        self.lat = lat
        self.lon = lon
    }

    public func toDictionary() -> [String: Any] {
        var dict: [String: Any] = [
            "id": id,
            "at": at,
            "event": event,
            "detail": detail,
        ]
        if let lat = lat, let lon = lon {
            dict["lat"] = lat
            dict["lon"] = lon
        }
        return dict
    }
}

public struct ChildRemoteCommand: Equatable, Sendable {
    public let id: String
    public let kind: String
    public let minutes: Int?
    public let expiresAt: Int64?
    public let salt: String?
    public let verifier: String?
    public let isPassword: Bool
}

public struct ChildGrant: Equatable, Sendable {
    public let id: String
    public let minutes: Int
    public let until: Int64
}

public struct ChildRequestDecision: Equatable, Sendable {
    public let id: String
    public let kind: String
    public let state: String
    public let minutes: Int
    public let until: Int64
}

public struct ChildSyncReply: Sendable {
    public let pending: Bool
    public let confirmation: String?
    public let subscriptionEnded: Bool
    public let releaseKiosk: Bool
    public let endReason: String?
    public let restoreHold: Bool
    public let childName: String?
    public let planOwner: String?
    public let planKind: String?
    public let timeFormat: String?
    public let revision: Int64?
    public let dnsHost: String?
    public let onlineMinutes: Int?
    public let timeRequestsEnabled: Bool
    public let unlockRequestsEnabled: Bool
    public let weeklyPolicies: [SharedWeeklyPolicy]
    public let deviceCommands: [ChildRemoteCommand]
    public let parentPins: [ParentPinCredential]?
    public let ackedLocationAt: Int64
    public let ackedAuditIds: [String]
    public let timeGrant: ChildGrant?
    public let decision: ChildRequestDecision?
    public let serverTime: Int64?
}

public struct ChildSyncError: LocalizedError, Sendable {
    public let message: String
    public let statusCode: Int?
    public var errorDescription: String? { message }
}

// MARK: - Child Sync API Client

public final class ChildSyncAPI: @unchecked Sendable {
    public static let shared = ChildSyncAPI()
    public static let maxPayloadBytes = 15_000
    public static let maxLocationBatch = 40
    public static let maxAuditBatch = 15

    private let session: URLSession

    public init() {
        let cfg = URLSessionConfiguration.default
        cfg.timeoutIntervalForRequest = 12
        cfg.timeoutIntervalForResource = 20
        cfg.httpCookieStorage = nil
        self.session = URLSession(configuration: cfg)
    }

    public static func parsePairingPayload(_ raw: String) -> ChildPairingPayload? {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return nil }

        if trimmed.hasPrefix("{"),
           let data = trimmed.data(using: .utf8),
           let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
           let ticket = (obj["ticket"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines),
           ticket.count >= 16 {
            let hosts = (obj["hosts"] as? [String]) ?? []
            let validHost = hosts.first { candidate in
                guard let url = URL(string: candidate),
                      let scheme = url.scheme?.lowercased(),
                      scheme == "https",
                      url.host?.isEmpty == false else { return false }
                return true
            }
            let origin = (validHost ?? ChildKeychainStore.defaultOrigin).trimmingCharacters(in: CharacterSet(charactersIn: "/"))
            return ChildPairingPayload(host: origin, ticket: ticket)
        }

        // Bare URL-safe ticket fallback
        let allowed = CharacterSet(charactersIn: "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-_")
        if trimmed.count >= 16 && trimmed.count <= 128 && trimmed.unicodeScalars.allSatisfy({ allowed.contains($0) }) {
            return ChildPairingPayload(host: ChildKeychainStore.defaultOrigin, ticket: trimmed)
        }
        return nil
    }

    public static func parseSyncReply(_ dict: [String: Any]) -> ChildSyncReply {
        let policy = dict["policy"] as? [String: Any]
        let requests = policy?["requests"] as? [String: Any]
        let timeRule = requests?["time"] as? [String: Any]
        let unlockRule = requests?["unlock"] as? [String: Any]

        var weeklyPolicies: [SharedWeeklyPolicy] = []
        if let rawPolicies = dict["weeklyPolicies"] as? [[String: Any]] {
            weeklyPolicies = rawPolicies.enumerated().map { idx, obj in
                let rawWins = (obj["windows"] as? [[String: Any]]) ?? []
                let wins = rawWins.compactMap { w -> SharedWeeklyWindow? in
                    let days = (w["days"] as? [Int]) ?? (w["days"] as? [NSNumber])?.map(\.intValue) ?? []
                    guard !days.isEmpty else { return nil }
                    return SharedWeeklyWindow(
                        days: days,
                        start: (w["start"] as? String) ?? "08:00",
                        end: (w["end"] as? String) ?? "15:00"
                    )
                }
                return SharedWeeklyPolicy(
                    id: (obj["id"] as? String) ?? "pol-\(idx)",
                    name: (obj["name"] as? String) ?? "Policy",
                    color: (obj["color"] as? String) ?? "teal",
                    isDefault: (obj["isDefault"] as? Bool) ?? false,
                    windows: wins
                )
            }
        }

        var commands: [ChildRemoteCommand] = []
        if let rawCmds = dict["deviceCommands"] as? [[String: Any]] {
            commands = rawCmds.compactMap { c in
                guard let id = c["id"] as? String, !id.isEmpty,
                      let kind = c["kind"] as? String, !kind.isEmpty else { return nil }
                return ChildRemoteCommand(
                    id: id,
                    kind: kind,
                    minutes: FamilyPhoneHelpers.intValue(c["minutes"]),
                    expiresAt: FamilyPhoneHelpers.int64Value(c["expiresAt"]),
                    salt: c["salt"] as? String,
                    verifier: c["verifier"] as? String,
                    isPassword: (c["isPassword"] as? Bool) ?? false
                )
            }
        }

        var timeGrant: ChildGrant?
        if let tg = dict["timeGrant"] as? [String: Any],
           let gid = tg["id"] as? String,
           let until = FamilyPhoneHelpers.int64Value(tg["until"]) {
            timeGrant = ChildGrant(
                id: gid,
                minutes: FamilyPhoneHelpers.intValue(tg["minutes"]) ?? 15,
                until: until
            )
        }

        var decision: ChildRequestDecision?
        if let dec = dict["decision"] as? [String: Any],
           let did = dec["id"] as? String,
           let state = dec["state"] as? String {
            decision = ChildRequestDecision(
                id: did,
                kind: (dec["kind"] as? String) ?? "",
                state: state,
                minutes: FamilyPhoneHelpers.intValue(dec["minutes"]) ?? 0,
                until: FamilyPhoneHelpers.int64Value(dec["until"]) ?? 0
            )
        }

        let parsedParentPins: [ParentPinCredential]? = {
            guard let rawList = dict["parentPins"] as? [[String: Any]] else {
                return nil
            }
            return rawList.compactMap { row in
                guard let parent = row["parent"] as? String, !parent.isEmpty,
                      let salt = row["salt"] as? String, !salt.isEmpty,
                      let verifier = row["verifier"] as? String, !verifier.isEmpty else {
                    return nil
                }
                return ParentPinCredential(
                    parent: parent,
                    salt: salt,
                    verifier: verifier,
                    isPassword: (row["isPassword"] as? Bool) ?? false,
                    updatedAt: FamilyPhoneHelpers.int64Value(row["updatedAt"]) ?? 0
                )
            }
        }()

        return ChildSyncReply(
            pending: (dict["pending"] as? Bool) ?? false,
            confirmation: dict["confirmation"] as? String,
            subscriptionEnded: (dict["subscriptionEnded"] as? Bool) ?? false,
            releaseKiosk: (dict["releaseKiosk"] as? Bool) ?? false,
            endReason: dict["reason"] as? String,
            restoreHold: (dict["restoreHold"] as? Bool) ?? false,
            childName: dict["childName"] as? String,
            planOwner: dict["planOwner"] as? String,
            planKind: dict["planKind"] as? String,
            timeFormat: dict["timeFormat"] as? String,
            revision: FamilyPhoneHelpers.int64Value(policy?["revision"]),
            dnsHost: policy?["dns"] as? String,
            onlineMinutes: FamilyPhoneHelpers.intValue(policy?["onlineMinutes"]),
            timeRequestsEnabled: (timeRule?["enabled"] as? Bool) ?? true,
            unlockRequestsEnabled: (unlockRule?["enabled"] as? Bool) ?? true,
            weeklyPolicies: weeklyPolicies,
            deviceCommands: commands,
            parentPins: parsedParentPins,
            ackedLocationAt: FamilyPhoneHelpers.int64Value(dict["ackedLocationAt"]) ?? 0,
            ackedAuditIds: (dict["ackedAuditIds"] as? [String]) ?? [],
            timeGrant: timeGrant,
            decision: decision,
            serverTime: FamilyPhoneHelpers.int64Value(dict["serverTime"])
        )
    }

    public func enroll(
        origin: String,
        deviceId: String,
        proof: String,
        ticket: String,
        deviceModel: String
    ) async throws -> ChildSyncReply {
        let body: [String: Any] = [
            "ticket": ticket,
            "platform": "ios",
            "deviceModel": deviceModel,
        ]
        return try await post(origin: origin, deviceId: deviceId, proof: proof, body: body)
    }

    public func renewConfirmation(
        origin: String,
        deviceId: String,
        proof: String
    ) async throws -> ChildSyncReply {
        let body: [String: Any] = ["renewConfirmation": true]
        return try await post(origin: origin, deviceId: deviceId, proof: proof, body: body)
    }

    public func sync(
        origin: String,
        deviceId: String,
        proof: String,
        deviceModel: String,
        screenTimeAuth: String,
        screenTimeMode: String,
        hasPin: Bool,
        pinKind: String,
        activePolicyName: String,
        status: [String: Any],
        locationPoints: [ChildLocationSample],
        auditEvents: [ChildAuditEvent],
        ackedDeviceCommands: [String],
        pendingRequest: (id: String, kind: String)? = nil
    ) async throws -> ChildSyncReply {
        var locs = Array(locationPoints.prefix(Self.maxLocationBatch))
        var audits = Array(auditEvents.prefix(Self.maxAuditBatch))

        var body = Self.buildSyncBody(
            deviceModel: deviceModel,
            screenTimeAuth: screenTimeAuth,
            screenTimeMode: screenTimeMode,
            hasPin: hasPin,
            pinKind: pinKind,
            activePolicyName: activePolicyName,
            status: status,
            locationPoints: locs,
            auditEvents: audits,
            ackedDeviceCommands: ackedDeviceCommands,
            pendingRequest: pendingRequest
        )

        // Stay comfortably below the server's 16,384-byte request limit.
        while (try? JSONSerialization.data(withJSONObject: body).count ?? 0) ?? 0 > Self.maxPayloadBytes {
            if locs.count > 4 {
                locs.removeLast(max(1, locs.count / 2))
            } else if audits.count > 1 {
                audits.removeLast(1)
            } else {
                break
            }
            body = Self.buildSyncBody(
                deviceModel: deviceModel,
                screenTimeAuth: screenTimeAuth,
                screenTimeMode: screenTimeMode,
                hasPin: hasPin,
                pinKind: pinKind,
                activePolicyName: activePolicyName,
                status: status,
                locationPoints: locs,
                auditEvents: audits,
                ackedDeviceCommands: ackedDeviceCommands,
                pendingRequest: pendingRequest
            )
        }

        return try await post(origin: origin, deviceId: deviceId, proof: proof, body: body)
    }

    public static func buildSyncBody(
        deviceModel: String,
        screenTimeAuth: String,
        screenTimeMode: String,
        hasPin: Bool,
        pinKind: String,
        activePolicyName: String,
        status: [String: Any],
        locationPoints: [ChildLocationSample],
        auditEvents: [ChildAuditEvent],
        ackedDeviceCommands: [String],
        pendingRequest: (id: String, kind: String)?
    ) -> [String: Any] {
        var body: [String: Any] = [
            "platform": "ios",
            "deviceModel": deviceModel,
            "screenTimeAuth": screenTimeAuth,
            "screenTimeMode": screenTimeMode,
            "hasPin": hasPin,
            "pinKind": pinKind,
            "activePolicyName": activePolicyName,
            "status": status,
        ]
        if !locationPoints.isEmpty {
            body["locationPoints"] = locationPoints.map { $0.toDictionary() }
        }
        if !auditEvents.isEmpty {
            body["auditEvents"] = auditEvents.map { $0.toDictionary() }
        }
        if !ackedDeviceCommands.isEmpty {
            body["ackedDeviceCommands"] = ackedDeviceCommands
        }
        if let req = pendingRequest {
            body["request"] = req.id
            body["kind"] = req.kind
        }
        return body
    }

    private func post(
        origin: String,
        deviceId: String,
        proof: String,
        body: [String: Any]
    ) async throws -> ChildSyncReply {
        let base = origin.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        guard let url = URL(string: "\(base)/api/kids_phone/sync") else {
            throw ChildSyncError(message: "Invalid server address.", statusCode: nil)
        }
        var req = URLRequest(url: url)
        req.httpMethod = "POST"
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.setValue("ios", forHTTPHeaderField: "X-FamilyPhone-Client")
        req.setValue(deviceId, forHTTPHeaderField: "X-Device")
        req.setValue(proof, forHTTPHeaderField: "X-Device-Proof")
        req.httpBody = try JSONSerialization.data(withJSONObject: body)

        let (data, resp) = try await session.data(for: req)
        let code = (resp as? HTTPURLResponse)?.statusCode ?? 0
        guard (200...299).contains(code) else {
            let msg: String
            switch code {
            case 403: msg = "Pairing code expired or device was unpaired."
            case 413: msg = "Sync payload was too large. Retrying shortly."
            case 429: msg = "Too many check-ins. Please wait a moment."
            case 500...599: msg = "Server is temporarily unavailable."
            default: msg = "Sync failed (HTTP \(code))."
            }
            throw ChildSyncError(message: msg, statusCode: code)
        }
        guard let dict = try JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            throw ChildSyncError(message: "Unexpected response from server.", statusCode: code)
        }
        return Self.parseSyncReply(dict)
    }
}
