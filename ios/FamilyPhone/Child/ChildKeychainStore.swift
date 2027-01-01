import CommonCrypto
import Foundation
import Security

// MARK: - Device Role Routing

public enum DeviceRole: String, Equatable, Sendable {
    case parent
    case child
}

public enum DeviceRoleStore {
    public static let roleKey = "device_role"

    public static func currentRole(
        defaults: UserDefaults = .standard,
        hasParentSession: Bool = KeychainStore.sessionToken != nil,
        hasChildDevice: Bool = ChildKeychainStore.deviceId != nil
    ) -> DeviceRole? {
        if let raw = defaults.string(forKey: roleKey), let role = DeviceRole(rawValue: raw) {
            return role
        }
        // Seamless 1.0 -> 1.1 upgrade: existing signed-in parents go straight into Parent Mode.
        if hasParentSession {
            defaults.set(DeviceRole.parent.rawValue, forKey: roleKey)
            return .parent
        }
        if hasChildDevice {
            defaults.set(DeviceRole.child.rawValue, forKey: roleKey)
            return .child
        }
        return nil
    }

    public static func setRole(_ role: DeviceRole?, defaults: UserDefaults = .standard) {
        if let role = role {
            defaults.set(role.rawValue, forKey: roleKey)
        } else {
            defaults.removeObject(forKey: roleKey)
        }
    }
}

// MARK: - Child Mode Keychain Storage

public struct ParentPinCredential: Codable, Equatable, Sendable {
    public let parent: String
    public let salt: String
    public let verifier: String
    public let isPassword: Bool
    public let updatedAt: Int64

    public init(parent: String, salt: String, verifier: String, isPassword: Bool, updatedAt: Int64 = 0) {
        self.parent = parent
        self.salt = salt
        self.verifier = verifier
        self.isPassword = isPassword
        self.updatedAt = updatedAt
    }
}

public enum ChildKeychainStore {
    private static let service = "app.familyphone.child"
    private static let deviceIdAccount = "device_id"
    private static let deviceProofAccount = "device_proof"
    private static let serverOriginAccount = "server_origin"
    private static let childNameAccount = "child_name"
    private static let recoverySaltAccount = "recovery_salt"
    private static let recoveryVerifierAccount = "recovery_verifier"
    private static let parentPinsAccount = "parent_pins"
    private static let confirmedKey = "child_device_confirmed"
    private static let recoveryIsPasswordKey = "child_recovery_is_password"

    public static let defaultOrigin = "https://familyphone.app"

    public static var deviceId: String? {
        get { readString(account: deviceIdAccount) }
        set { writeOrDelete(newValue, account: deviceIdAccount) }
    }

    public static var deviceProof: String? {
        get { readString(account: deviceProofAccount) }
        set { writeOrDelete(newValue, account: deviceProofAccount) }
    }

    public static var serverOrigin: String {
        get {
            let stored = readString(account: serverOriginAccount)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            return stored.isEmpty ? defaultOrigin : stored
        }
        set {
            let clean = newValue.trimmingCharacters(in: .whitespacesAndNewlines)
            writeOrDelete(clean.isEmpty ? nil : clean, account: serverOriginAccount)
        }
    }

    public static var childName: String? {
        get { readString(account: childNameAccount) }
        set { writeOrDelete(newValue, account: childNameAccount) }
    }

    public static var confirmed: Bool {
        get { UserDefaults.standard.bool(forKey: confirmedKey) }
        set { UserDefaults.standard.set(newValue, forKey: confirmedKey) }
    }

    public static var recoverySalt: String? {
        get { readString(account: recoverySaltAccount) }
        set { writeOrDelete(newValue, account: recoverySaltAccount) }
    }

    public static var recoveryVerifier: String? {
        get { readString(account: recoveryVerifierAccount) }
        set { writeOrDelete(newValue, account: recoveryVerifierAccount) }
    }

    public static var recoveryIsPassword: Bool {
        get { UserDefaults.standard.bool(forKey: recoveryIsPasswordKey) }
        set { UserDefaults.standard.set(newValue, forKey: recoveryIsPasswordKey) }
    }

    public static var parentPins: [ParentPinCredential] {
        get {
            guard let raw = readString(account: parentPinsAccount),
                  let data = raw.data(using: .utf8),
                  let decoded = try? JSONDecoder().decode([ParentPinCredential].self, from: data) else {
                return []
            }
            return decoded
        }
        set {
            if newValue.isEmpty {
                delete(account: parentPinsAccount)
            } else if let data = try? JSONEncoder().encode(newValue),
                      let text = String(data: data, encoding: .utf8) {
                saveString(text, account: parentPinsAccount)
            }
        }
    }

    public static var anyParentUsesPassword: Bool {
        let pins = parentPins
        if !pins.isEmpty {
            return pins.contains(where: \.isPassword)
        }
        return recoveryIsPassword
    }

    public static var hasRecoveryPasscode: Bool {
        if !parentPins.isEmpty {
            return true
        }
        guard let s = recoverySalt, !s.isEmpty,
              let v = recoveryVerifier, !v.isEmpty else {
            return false
        }
        return true
    }

    public static func generateHexBytes(byteCount: Int) -> String {
        var bytes = [UInt8](repeating: 0, count: max(1, byteCount))
        _ = SecRandomCopyBytes(kSecRandomDefault, bytes.count, &bytes)
        return bytes.map { String(format: "%02x", $0) }.joined()
    }

    public static func clearChildCredentials() {
        for account in [
            deviceIdAccount,
            deviceProofAccount,
            serverOriginAccount,
            childNameAccount,
            recoverySaltAccount,
            recoveryVerifierAccount,
            parentPinsAccount,
        ] {
            delete(account: account)
        }
        UserDefaults.standard.removeObject(forKey: confirmedKey)
        UserDefaults.standard.removeObject(forKey: recoveryIsPasswordKey)
        SharedChildStore.clearSnapshot()
    }

    private static func writeOrDelete(_ value: String?, account: String) {
        if let v = value, !v.isEmpty {
            saveString(v, account: account)
        } else {
            delete(account: account)
        }
    }

    private static func saveString(_ value: String, account: String) {
        let data = Data(value.utf8)
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
        ]
        SecItemDelete(query as CFDictionary)
        var attrs = query
        attrs[kSecValueData as String] = data
        attrs[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlock
        SecItemAdd(attrs as CFDictionary, nil)
    }

    private static func readString(account: String) -> String? {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
            kSecReturnData as String: true,
            kSecMatchLimit as String: kSecMatchLimitOne,
        ]
        var result: AnyObject?
        guard SecItemCopyMatching(query as CFDictionary, &result) == errSecSuccess,
              let data = result as? Data,
              let text = String(data: data, encoding: .utf8),
              !text.isEmpty else {
            return nil
        }
        return text
    }

    private static func delete(account: String) {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
        ]
        SecItemDelete(query as CFDictionary)
    }
}

// MARK: - Offline Parent PIN Verifier (PBKDF2-HMAC-SHA256 matching hosted/service.py)

public enum RecoveryPinVerifier {
    public static let defaultIterations: UInt32 = 600_000
    public static let keyByteLength: Int = 32

    public static func deriveKeyBase64(
        candidateCode: String,
        salt: String,
        iterations: UInt32 = defaultIterations
    ) -> String? {
        let passwordData = Array(candidateCode.utf8)
        let saltData = Array(salt.utf8)
        var derived = [UInt8](repeating: 0, count: keyByteLength)

        let status = CCKeyDerivationPBKDF(
            CCPBKDFAlgorithm(kCCPBKDF2),
            candidateCode,
            passwordData.count,
            saltData,
            saltData.count,
            CCPseudoRandomAlgorithm(kCCPRFHmacAlgSHA256),
            iterations,
            &derived,
            derived.count
        )
        guard status == kCCSuccess else {
            return nil
        }
        return Data(derived).base64EncodedString()
    }

    public static func verify(
        candidateCode: String,
        salt: String,
        expectedBase64: String,
        iterations: UInt32 = defaultIterations
    ) -> Bool {
        guard !candidateCode.isEmpty,
              !salt.isEmpty,
              let expectedData = Data(base64Encoded: expectedBase64),
              let derivedBase64 = deriveKeyBase64(
                  candidateCode: candidateCode,
                  salt: salt,
                  iterations: iterations
              ),
              let derivedData = Data(base64Encoded: derivedBase64),
              expectedData.count == derivedData.count else {
            return false
        }
        var diff: UInt8 = 0
        for (a, b) in zip(expectedData, derivedData) {
            diff |= (a ^ b)
        }
        return diff == 0
    }

    public static func matchParent(
        candidateCode: String,
        credentials: [ParentPinCredential],
        iterations: UInt32 = defaultIterations
    ) -> String? {
        for cred in credentials {
            if verify(
                candidateCode: candidateCode,
                salt: cred.salt,
                expectedBase64: cred.verifier,
                iterations: iterations
            ) {
                return cred.parent
            }
        }
        return nil
    }
}
