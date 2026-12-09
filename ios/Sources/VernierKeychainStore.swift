import Foundation
import Security

enum QWeatherHostValidationError: Error, LocalizedError, Equatable, Sendable {
    case empty
    case insecureHttpNotAllowed
    case unsupportedScheme
    case containsWhitespace
    case containsUserInfo
    case containsPathOrQueryOrFragment
    case containsPort
    case ipLiteralNotAllowed
    case localhostNotAllowed
    case invalidCharacters
    case invalidDomainSuffix
    case insufficientDomainLabels

    var errorDescription: String? {
        switch self {
        case .empty:
            return "请输入和风天气 API Host"
        case .insecureHttpNotAllowed:
            return "不允许使用不安全的 http://，请仅填写 *.qweatherapi.com 域名"
        case .unsupportedScheme:
            return "不支持该协议前缀，请仅填写 *.qweatherapi.com 域名"
        case .containsWhitespace:
            return "API Host 不能包含空白字符"
        case .containsUserInfo:
            return "API Host 不能包含用户信息 (@)"
        case .containsPathOrQueryOrFragment:
            return "API Host 不能包含路径、查询参数或锚点"
        case .containsPort:
            return "API Host 不能包含端口号"
        case .ipLiteralNotAllowed:
            return "不允许使用 IP 地址，请填写专属 *.qweatherapi.com 域名"
        case .localhostNotAllowed:
            return "不允许使用 localhost，请填写专属 *.qweatherapi.com 域名"
        case .invalidCharacters:
            return "API Host 包含无效字符"
        case .invalidDomainSuffix:
            return "API Host 必须以 .qweatherapi.com 结尾"
        case .insufficientDomainLabels:
            return "API Host 必须包含专属子域名（如 abcxyz.qweatherapi.com）"
        }
    }
}

enum QWeatherHostValidator {
    static func validateAndNormalize(_ raw: String) -> Result<String, QWeatherHostValidationError> {
        var candidate = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !candidate.isEmpty else { return .failure(.empty) }

        let lowerPrefix = candidate.lowercased()
        if lowerPrefix.hasPrefix("http://") {
            return .failure(.insecureHttpNotAllowed)
        }
        if lowerPrefix.hasPrefix("https://") {
            candidate = String(candidate.dropFirst("https://".count))
        } else if candidate.contains("://") {
            return .failure(.unsupportedScheme)
        }

        while candidate.hasSuffix("/") {
            candidate.removeLast()
        }
        guard !candidate.isEmpty else { return .failure(.empty) }

        if candidate.rangeOfCharacter(from: .whitespacesAndNewlines) != nil {
            return .failure(.containsWhitespace)
        }
        if candidate.contains("@") {
            return .failure(.containsUserInfo)
        }
        if candidate.contains("/") || candidate.contains("?") || candidate.contains("#") {
            return .failure(.containsPathOrQueryOrFragment)
        }
        if candidate.contains("[") || candidate.contains("]") || candidate.filter({ $0 == ":" }).count >= 2 {
            return .failure(.ipLiteralNotAllowed)
        }
        if candidate.contains(":") {
            return .failure(.containsPort)
        }

        let host = candidate.lowercased()
        if host == "localhost" || host.hasSuffix(".localhost") {
            return .failure(.localhostNotAllowed)
        }

        let labels = host.split(separator: ".", omittingEmptySubsequences: false).map(String.init)
        if labels.count == 4, labels.allSatisfy({ isIPv4Octet($0) }) {
            return .failure(.ipLiteralNotAllowed)
        }

        guard labels.allSatisfy({ isValidHostnameLabel($0) }) else {
            return .failure(.invalidCharacters)
        }
        guard host.hasSuffix(".qweatherapi.com") else {
            return .failure(.invalidDomainSuffix)
        }
        guard labels.count >= 3 else {
            return .failure(.insufficientDomainLabels)
        }

        return .success(host)
    }

    private static func isIPv4Octet(_ label: String) -> Bool {
        guard !label.isEmpty, label.count <= 3,
              label.allSatisfy({ $0.isASCII && $0.isNumber }),
              let value = Int(label) else {
            return false
        }
        return (0...255).contains(value)
    }

    private static func isValidHostnameLabel(_ label: String) -> Bool {
        guard (1...63).contains(label.count),
              let first = label.first, let last = label.last,
              first != "-", last != "-" else {
            return false
        }
        return label.unicodeScalars.allSatisfy { scalar in
            (scalar.value >= 97 && scalar.value <= 122) // a-z
                || (scalar.value >= 48 && scalar.value <= 57) // 0-9
                || scalar.value == 45 // -
        }
    }
}

enum VernierKeychainError: Error, LocalizedError, Equatable, Sendable {
    case encodingFailed
    case unhandledStatus(OSStatus)

    var errorDescription: String? {
        switch self {
        case .encodingFailed:
            return "凭据编码失败"
        case .unhandledStatus(let status):
            return "钥匙串操作失败 (OSStatus \(status))"
        }
    }
}

final class VernierKeychainStore: @unchecked Sendable, CustomStringConvertible, CustomDebugStringConvertible {
    enum Key: String, CaseIterable, Sendable {
        case apiKey = "qweather.apiKey"
        case jwtKeyId = "qweather.jwtKeyId"
        case jwtProjectId = "qweather.jwtProjectId"
        case jwtPrivateKeyPem = "qweather.jwtPrivateKeyPem"
    }

    static let defaultService = "com.vernierweather.app.qweather"

    let service: String
    private let lock = NSLock()

    init(service: String = VernierKeychainStore.defaultService) {
        self.service = service
    }

    var description: String { "VernierKeychainStore(<redacted>)" }
    var debugDescription: String { "VernierKeychainStore(<redacted>)" }

    func save(_ value: String, for key: Key) throws {
        guard let data = value.data(using: .utf8) else {
            throw VernierKeychainError.encodingFailed
        }

        lock.lock()
        defer { lock.unlock() }

        let query: [CFString: Any] = [
            kSecClass: kSecClassGenericPassword,
            kSecAttrService: service,
            kSecAttrAccount: key.rawValue
        ]

        let attributes: [CFString: Any] = [
            kSecValueData: data,
            kSecAttrAccessible: kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        ]

        let updateStatus = SecItemUpdate(query as CFDictionary, attributes as CFDictionary)
        if updateStatus == errSecSuccess {
            return
        }
        if updateStatus != errSecItemNotFound {
            throw VernierKeychainError.unhandledStatus(updateStatus)
        }

        var addQuery = query
        addQuery[kSecValueData] = data
        addQuery[kSecAttrAccessible] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        let addStatus = SecItemAdd(addQuery as CFDictionary, nil)
        guard addStatus == errSecSuccess else {
            throw VernierKeychainError.unhandledStatus(addStatus)
        }
    }

    func load(_ key: Key) -> String? {
        lock.lock()
        defer { lock.unlock() }

        let query: [CFString: Any] = [
            kSecClass: kSecClassGenericPassword,
            kSecAttrService: service,
            kSecAttrAccount: key.rawValue,
            kSecReturnData: true,
            kSecMatchLimit: kSecMatchLimitOne
        ]

        var item: CFTypeRef?
        let status = SecItemCopyMatching(query as CFDictionary, &item)
        guard status == errSecSuccess, let data = item as? Data else {
            return nil
        }
        return String(data: data, encoding: .utf8)
    }

    func delete(_ key: Key) {
        lock.lock()
        defer { lock.unlock() }

        let query: [CFString: Any] = [
            kSecClass: kSecClassGenericPassword,
            kSecAttrService: service,
            kSecAttrAccount: key.rawValue
        ]
        _ = SecItemDelete(query as CFDictionary)
    }

    func clearAll() {
        for key in Key.allCases {
            delete(key)
        }
    }

    func hasApiKey() -> Bool {
        guard let key = load(.apiKey) else { return false }
        return !key.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
    }

    func hasJwtCredentials() -> Bool {
        guard let kid = load(.jwtKeyId),
              let pid = load(.jwtProjectId),
              let pem = load(.jwtPrivateKeyPem) else {
            return false
        }
        return !kid.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            && !pid.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            && !pem.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
    }
}
