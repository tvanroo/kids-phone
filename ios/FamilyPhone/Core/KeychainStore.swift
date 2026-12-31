import Foundation
import Security

public enum KeychainStore {
    private static let service = "app.familyphone.parent"
    private static let tokenAccount = "session_token"
    private static let userAccount = "username"
    private static let notifiedRequestsKey = "notified_request_ids"
    private static let notifiedAlertsKey = "notified_school_alert_ids"

    public static var sessionToken: String? {
        get { readString(account: tokenAccount) }
        set {
            if let v = newValue, !v.isEmpty {
                saveString(v, account: tokenAccount)
            } else {
                delete(account: tokenAccount)
            }
        }
    }

    public static var username: String? {
        get { readString(account: userAccount) }
        set {
            if let v = newValue, !v.isEmpty {
                saveString(v, account: userAccount)
            } else {
                delete(account: userAccount)
            }
        }
    }

    public static func notifiedRequestIds() -> Set<String> {
        Set(UserDefaults.standard.stringArray(forKey: notifiedRequestsKey) ?? [])
    }

    public static func saveNotifiedRequestIds(_ ids: Set<String>) {
        UserDefaults.standard.set(Array(ids), forKey: notifiedRequestsKey)
    }

    public static func notifiedAlertIds() -> Set<String> {
        Set(UserDefaults.standard.stringArray(forKey: notifiedAlertsKey) ?? [])
    }

    public static func saveNotifiedAlertIds(_ ids: Set<String>) {
        UserDefaults.standard.set(Array(ids), forKey: notifiedAlertsKey)
    }

    public static func clearSession() {
        delete(account: tokenAccount)
        delete(account: userAccount)
        UserDefaults.standard.removeObject(forKey: notifiedRequestsKey)
        UserDefaults.standard.removeObject(forKey: notifiedAlertsKey)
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
