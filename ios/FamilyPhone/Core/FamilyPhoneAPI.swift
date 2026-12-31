import Foundation
import UIKit

public struct FamilyPhoneAPIError: LocalizedError, Sendable {
    public let message: String
    public let statusCode: Int?
    public var errorDescription: String? { message }
}

public final class FamilyPhoneAPI: @unchecked Sendable {
    public static let shared = FamilyPhoneAPI()
    public static let origin = "https://familyphone.app"

    private let session: URLSession
    private let iconCache = NSCache<NSString, UIImage>()

    public init() {
        let cfg = URLSessionConfiguration.default
        cfg.timeoutIntervalForRequest = 12
        cfg.timeoutIntervalForResource = 20
        cfg.httpCookieStorage = nil
        self.session = URLSession(configuration: cfg)
        iconCache.countLimit = 180
    }

    private func post(_ body: [String: Any]) async throws -> [String: Any] {
        guard let url = URL(string: "\(Self.origin)/api") else {
            throw FamilyPhoneAPIError(message: "Invalid server URL.", statusCode: nil)
        }
        var req = URLRequest(url: url)
        req.httpMethod = "POST"
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.setValue("ios", forHTTPHeaderField: "X-FamilyPhone-Client")
        if let tok = KeychainStore.sessionToken {
            req.setValue(tok, forHTTPHeaderField: "X-Parent-Session")
        }
        req.httpBody = try JSONSerialization.data(withJSONObject: body)

        let (data, resp) = try await session.data(for: req)
        let code = (resp as? HTTPURLResponse)?.statusCode ?? 0
        guard (200...299).contains(code) else {
            let op = (body["op"] as? String) ?? ""
            throw FamilyPhoneAPIError(
                message: FamilyPhoneHelpers.formatApiError(op: op, code: code),
                statusCode: code
            )
        }
        guard let parsed = try JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            throw FamilyPhoneAPIError(message: "Unexpected response from server.", statusCode: code)
        }
        if (parsed["signedOut"] as? Bool) == true {
            KeychainStore.clearSession()
        } else if let tok = parsed["sessionToken"] as? String, !tok.isEmpty {
            KeychainStore.sessionToken = tok
            if let user = parsed["user"] as? String, !user.isEmpty {
                KeychainStore.username = user
            }
        }
        return parsed
    }

    public func login(identifier: String, phrase: String) async throws -> HouseholdState {
        let dict = try await post([
            "op": "login",
            "identifier": identifier.trimmingCharacters(in: .whitespacesAndNewlines),
            "phrase": phrase,
        ])
        return FamilyPhoneHelpers.parseHouseholdState(dict)
    }

    public func register(name: String, phrase: String, email: String, phone: String) async throws -> HouseholdState {
        var body: [String: Any] = [
            "op": "register",
            "name": name.trimmingCharacters(in: .whitespacesAndNewlines),
            "phrase": phrase,
        ]
        let e = email.trimmingCharacters(in: .whitespacesAndNewlines)
        let p = phone.trimmingCharacters(in: .whitespacesAndNewlines)
        if !e.isEmpty { body["email"] = e }
        if !p.isEmpty { body["phone"] = p }
        let dict = try await post(body)
        return FamilyPhoneHelpers.parseHouseholdState(dict)
    }

    public func join(identifier: String, phrase: String, code: String) async throws -> HouseholdState {
        let cleanId = identifier.trimmingCharacters(in: .whitespacesAndNewlines)
        var body: [String: Any] = [
            "op": "join",
            "name": cleanId,
            "phrase": phrase,
            "code": code.trimmingCharacters(in: .whitespacesAndNewlines),
        ]
        if cleanId.contains("@") { body["email"] = cleanId }
        let dict = try await post(body)
        return FamilyPhoneHelpers.parseHouseholdState(dict)
    }

    public func requestRecovery(identifier: String) async throws {
        _ = try await post([
            "op": "requestRecovery",
            "identifier": identifier.trimmingCharacters(in: .whitespacesAndNewlines),
        ])
    }

    public func read() async throws -> HouseholdState {
        let dict = try await post(["op": "read"])
        return FamilyPhoneHelpers.parseHouseholdState(dict)
    }

    public func logout() async {
        _ = try? await post(["op": "logout"])
        KeychainStore.clearSession()
    }

    public func call(
        op: String,
        state: HouseholdState?,
        extra: [String: Any] = [:]
    ) async throws -> HouseholdState {
        var body = extra
        body["op"] = op
        if let pid = state?.plan?.id, !pid.isEmpty, body["period"] == nil {
            body["period"] = pid
        }
        if let rev = state?.revision, rev >= 0, body["revision"] == nil {
            body["revision"] = rev
        }
        let dict = try await post(body)
        return FamilyPhoneHelpers.parseHouseholdState(dict)
    }

    public func dismissSchoolAlert(alertId: String, state: HouseholdState? = nil) async throws -> HouseholdState {
        var body: [String: Any] = ["op": "dismissSchoolAlert", "id": alertId]
        if let pid = state?.plan?.id, !pid.isEmpty {
            body["period"] = pid
        }
        let dict = try await post(body)
        return FamilyPhoneHelpers.parseHouseholdState(dict)
    }

    public func fetchLocationHistory(hours: Int) async throws -> (tracks: [String: [TrackPoint]], latest: [String: ChildLocation]) {
        let dict = try await post(["op": "locationHistory", "hours": hours])
        let action = dict["action"] as? [String: Any]
        let hist = action?["locationHistory"] as? [String: Any]
        let rawTracks = hist?["tracks"] as? [String: [[Any]]] ?? [:]
        var tracks: [String: [TrackPoint]] = [:]
        for (child, arr) in rawTracks {
            let pts: [TrackPoint] = arr.compactMap { row in
                guard row.count >= 3,
                      let at = FamilyPhoneHelpers.int64Value(row[0]), at > 0,
                      let lat = FamilyPhoneHelpers.doubleValue(row[1]),
                      let lon = FamilyPhoneHelpers.doubleValue(row[2]) else { return nil }
                return TrackPoint(
                    atSec: at,
                    lat: lat,
                    lon: lon,
                    acc: row.count > 3 ? (FamilyPhoneHelpers.intValue(row[3]) ?? 0) : 0,
                    speed: row.count > 4 ? (FamilyPhoneHelpers.doubleValue(row[4]) ?? 0) : 0,
                    battery: row.count > 5 ? (FamilyPhoneHelpers.intValue(row[5]) ?? -1) : -1
                )
            }
            if !pts.isEmpty { tracks[child] = pts }
        }
        let parsed = FamilyPhoneHelpers.parseHouseholdState(dict)
        return (tracks, parsed.latestLocations)
    }

    public func cachedAppIcon(pkg: String, digest: String) -> UIImage? {
        iconCache.object(forKey: "\(pkg):\(digest)" as NSString)
    }

    public func fetchAppIcon(pkg: String, digest: String) async -> UIImage? {
        let key = "\(pkg):\(digest)" as NSString
        if let cached = iconCache.object(forKey: key) { return cached }
        guard let tok = KeychainStore.sessionToken else { return nil }
        var comps = URLComponents(string: "\(Self.origin)/api/app-icon")
        var items = [URLQueryItem(name: "pkg", value: pkg)]
        if !digest.isEmpty { items.append(URLQueryItem(name: "v", value: digest)) }
        comps?.queryItems = items
        guard let url = comps?.url else { return nil }
        var req = URLRequest(url: url)
        req.setValue("ios", forHTTPHeaderField: "X-FamilyPhone-Client")
        req.setValue(tok, forHTTPHeaderField: "X-Parent-Session")
        do {
            let (data, resp) = try await session.data(for: req)
            guard (resp as? HTTPURLResponse)?.statusCode == 200,
                  let image = UIImage(data: data) else { return nil }
            iconCache.setObject(image, forKey: key)
            return image
        } catch {
            return nil
        }
    }
}
