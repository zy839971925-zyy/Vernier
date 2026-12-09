import CryptoKit
import Foundation

enum QWeatherJWTError: Error, LocalizedError, Equatable, Sendable {
    case emptyCredentials
    case invalidBase64
    case encryptedKeyUnsupported
    case unsupportedPEMType
    case invalidPKCS8Structure
    case unsupportedKeyAlgorithm
    case invalidKeyLength
    case mismatchedPublicKey
    case encodingFailed

    var errorDescription: String? {
        switch self {
        case .emptyCredentials:
            return "请填写完整的凭据 ID、项目 ID 与 Ed25519 私钥"
        case .invalidBase64:
            return "私钥 Base64 解码失败，请检查 PEM 或原始密钥格式"
        case .encryptedKeyUnsupported:
            return "不支持加密私钥，请使用未加密的 PKCS#8 Ed25519 私钥"
        case .unsupportedPEMType:
            return "不支持该 PEM 类型，请使用 PKCS#8 Ed25519 私钥"
        case .invalidPKCS8Structure:
            return "PKCS#8 私钥 ASN.1 DER 结构无效"
        case .unsupportedKeyAlgorithm:
            return "私钥算法不是 Ed25519 (OID 1.3.101.112)"
        case .invalidKeyLength:
            return "Ed25519 私钥长度无效（需 32 字节种子、64 字节密钥或 PKCS#8 DER）"
        case .mismatchedPublicKey:
            return "64 字节 Ed25519 密钥中的公钥与私钥种子不匹配"
        case .encodingFailed:
            return "JWT 编码失败"
        }
    }
}

struct QWeatherJWTSigner: Sendable, CustomStringConvertible, CustomDebugStringConvertible {
    let keyId: String
    let projectId: String
    private let seedData: Data

    var description: String { "QWeatherJWTSigner(keyId: \(keyId), projectId: \(projectId))" }
    var debugDescription: String { description }

    init(keyId: String, projectId: String, privateKeyPem: String) throws {
        let trimmedKid = keyId.trimmingCharacters(in: .whitespacesAndNewlines)
        let trimmedProject = projectId.trimmingCharacters(in: .whitespacesAndNewlines)
        let trimmedPem = privateKeyPem.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmedKid.isEmpty, !trimmedProject.isEmpty, !trimmedPem.isEmpty else {
            throw QWeatherJWTError.emptyCredentials
        }

        let seed = try Self.extractEd25519Seed(from: trimmedPem)
        // Validate immediately with CryptoKit
        _ = try Curve25519.Signing.PrivateKey(rawRepresentation: seed)

        self.keyId = trimmedKid
        self.projectId = trimmedProject
        self.seedData = seed
    }

    func sign(now: Date = Date()) throws -> String {
        try signToken(now: now).token
    }

    func signToken(now: Date = Date()) throws -> (token: String, expiresAt: Date) {
        let privateKey = try Curve25519.Signing.PrivateKey(rawRepresentation: seedData)
        let nowSec = Int64(floor(now.timeIntervalSince1970))
        let iat = nowSec - 30
        let exp = nowSec + 900
        let expiresAt = Date(timeIntervalSince1970: TimeInterval(exp))

        let encoder = JSONEncoder()
        encoder.outputFormatting = [.sortedKeys]

        let headerData = try encoder.encode(JWTHeader(alg: "EdDSA", kid: keyId))
        let payloadData = try encoder.encode(JWTPayload(sub: projectId, iat: iat, exp: exp))

        let signingInput = "\(Self.base64URL(headerData)).\(Self.base64URL(payloadData))"
        guard let inputData = signingInput.data(using: .utf8) else {
            throw QWeatherJWTError.encodingFailed
        }
        let signature = try privateKey.signature(for: inputData)
        let token = "\(signingInput).\(Self.base64URL(signature))"
        return (token, expiresAt)
    }

    // MARK: - Key Parsing

    static func extractEd25519Seed(from rawInput: String) throws -> Data {
        let trimmed = rawInput.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { throw QWeatherJWTError.emptyCredentials }

        let pemBegin = "-----BEGIN "
        let pemEnd = "-----END "
        let pkcs8Begin = pemBegin + "PRIVATE KEY-----"
        let pkcs8End = pemEnd + "PRIVATE KEY-----"
        let encryptedBegin = pemBegin + "ENCRYPTED PRIVATE KEY-----"

        if trimmed.contains(encryptedBegin) {
            throw QWeatherJWTError.encryptedKeyUnsupported
        }

        let hasPemHeader = trimmed.contains(pemBegin) || trimmed.contains(pemEnd)
        let base64Body: String
        if hasPemHeader {
            guard trimmed.contains(pkcs8Begin) && trimmed.contains(pkcs8End) else {
                throw QWeatherJWTError.unsupportedPEMType
            }
            base64Body = trimmed
                .replacingOccurrences(of: pkcs8Begin, with: "")
                .replacingOccurrences(of: pkcs8End, with: "")
                .components(separatedBy: .whitespacesAndNewlines)
                .joined()
        } else {
            base64Body = trimmed
                .components(separatedBy: .whitespacesAndNewlines)
                .joined()
        }

        guard !base64Body.isEmpty, let decoded = Data(base64Encoded: base64Body) else {
            throw QWeatherJWTError.invalidBase64
        }

        if hasPemHeader || (decoded.count > 32 && decoded.first == 0x30) {
            return try parsePKCS8Ed25519DER(decoded)
        }

        if decoded.count == 32 {
            return decoded
        }

        if decoded.count == 64 {
            let seed = decoded.prefix(32)
            let expectedPub = decoded.suffix(32)
            let derived = try Curve25519.Signing.PrivateKey(rawRepresentation: seed)
            guard derived.publicKey.rawRepresentation == Data(expectedPub) else {
                throw QWeatherJWTError.mismatchedPublicKey
            }
            return Data(seed)
        }

        throw QWeatherJWTError.invalidKeyLength
    }

    /// Parses RFC 8410 PKCS#8 Ed25519 PrivateKeyInfo DER and validates OID 1.3.101.112 (`06 03 2B 65 70`).
    private static func parsePKCS8Ed25519DER(_ data: Data) throws -> Data {
        let bytes = [UInt8](data)
        var rootOffset = 0
        let root = try readTLV(from: bytes, at: &rootOffset)
        guard root.tag == 0x30, rootOffset == bytes.count else {
            throw QWeatherJWTError.invalidPKCS8Structure
        }

        let seqBytes = [UInt8](root.value)
        var offset = 0

        // 1. Version INTEGER (0 or 1)
        let version = try readTLV(from: seqBytes, at: &offset)
        guard version.tag == 0x02, version.value.count == 1,
              let verByte = version.value.first, verByte == 0x00 || verByte == 0x01 else {
            throw QWeatherJWTError.invalidPKCS8Structure
        }

        // 2. AlgorithmIdentifier SEQUENCE containing OID 1.3.101.112 (06 03 2B 65 70)
        let algSeq = try readTLV(from: seqBytes, at: &offset)
        guard algSeq.tag == 0x30 else {
            throw QWeatherJWTError.invalidPKCS8Structure
        }
        let algBytes = [UInt8](algSeq.value)
        var algOffset = 0
        let oid = try readTLV(from: algBytes, at: &algOffset)
        guard oid.tag == 0x06 else {
            throw QWeatherJWTError.invalidPKCS8Structure
        }
        let ed25519OID: [UInt8] = [0x2B, 0x65, 0x70]
        guard Array(oid.value) == ed25519OID else {
            throw QWeatherJWTError.unsupportedKeyAlgorithm
        }

        // 3. PrivateKey OCTET STRING wrapping CurvePrivateKey OCTET STRING (32 bytes)
        let outerOctet = try readTLV(from: seqBytes, at: &offset)
        guard outerOctet.tag == 0x04 else {
            throw QWeatherJWTError.invalidPKCS8Structure
        }
        let innerBytes = [UInt8](outerOctet.value)
        var innerOffset = 0
        let innerOctet = try readTLV(from: innerBytes, at: &innerOffset)
        guard innerOctet.tag == 0x04, innerOffset == innerBytes.count, innerOctet.value.count == 32 else {
            throw QWeatherJWTError.invalidPKCS8Structure
        }

        return Data(innerOctet.value)
    }

    private static func readTLV(
        from bytes: [UInt8],
        at offset: inout Int
    ) throws -> (tag: UInt8, value: ArraySlice<UInt8>) {
        guard offset < bytes.count else {
            throw QWeatherJWTError.invalidPKCS8Structure
        }
        let tag = bytes[offset]
        offset += 1

        guard offset < bytes.count else {
            throw QWeatherJWTError.invalidPKCS8Structure
        }
        let lenByte = bytes[offset]
        offset += 1

        let length: Int
        if lenByte < 0x80 {
            length = Int(lenByte)
        } else {
            let count = Int(lenByte & 0x7F)
            guard count > 0, count <= 4, offset + count <= bytes.count else {
                throw QWeatherJWTError.invalidPKCS8Structure
            }
            var computed = 0
            for i in 0..<count {
                computed = (computed << 8) | Int(bytes[offset + i])
            }
            offset += count
            length = computed
        }

        guard length >= 0, offset + length <= bytes.count else {
            throw QWeatherJWTError.invalidPKCS8Structure
        }
        let slice = bytes[offset..<(offset + length)]
        offset += length
        return (tag, slice)
    }

    static func base64URL(_ data: Data) -> String {
        data.base64EncodedString()
            .replacingOccurrences(of: "+", with: "-")
            .replacingOccurrences(of: "/", with: "_")
            .replacingOccurrences(of: "=", with: "")
    }

    private struct JWTHeader: Encodable {
        let alg: String
        let kid: String
    }

    private struct JWTPayload: Encodable {
        let sub: String
        let iat: Int64
        let exp: Int64
    }
}

actor QWeatherJWTAuthProvider: QWeatherAuthProvider {
    private let keychain: VernierKeychainStore?
    private let fixedSigner: QWeatherJWTSigner?
    private var cachedToken: String?
    private var cachedExpiresAt: Date?
    private var cachedCredentialHash: String?

    init(keychain: VernierKeychainStore = VernierKeychainStore()) {
        self.keychain = keychain
        self.fixedSigner = nil
    }

    init(keyId: String, projectId: String, privateKeyPem: String) throws {
        self.keychain = nil
        self.fixedSigner = try QWeatherJWTSigner(
            keyId: keyId,
            projectId: projectId,
            privateKeyPem: privateKeyPem
        )
    }

    init(signer: QWeatherJWTSigner) {
        self.keychain = nil
        self.fixedSigner = signer
    }

    func invalidateCache() {
        cachedToken = nil
        cachedExpiresAt = nil
        cachedCredentialHash = nil
    }

    func currentAuthHeader() async throws -> QWeatherAuthHeader {
        let now = Date()
        if let fixedSigner {
            if let token = cachedToken, let exp = cachedExpiresAt, now.addingTimeInterval(60) < exp {
                return .jwtBearer(token)
            }
            let signed = try fixedSigner.signToken(now: now)
            cachedToken = signed.token
            cachedExpiresAt = signed.expiresAt
            return .jwtBearer(signed.token)
        }

        guard let keychain,
              let kid = keychain.load(.jwtKeyId)?.trimmingCharacters(in: .whitespacesAndNewlines),
              let pid = keychain.load(.jwtProjectId)?.trimmingCharacters(in: .whitespacesAndNewlines),
              let pem = keychain.load(.jwtPrivateKeyPem)?.trimmingCharacters(in: .whitespacesAndNewlines),
              !kid.isEmpty, !pid.isEmpty, !pem.isEmpty else {
            throw WeatherProviderError.notConfigured(.qweather)
        }

        let fingerprint = "\(kid)|\(pid)|\(pem.hashValue)"
        if fingerprint == cachedCredentialHash,
           let token = cachedToken,
           let exp = cachedExpiresAt,
           now.addingTimeInterval(60) < exp {
            return .jwtBearer(token)
        }

        let signer = try QWeatherJWTSigner(keyId: kid, projectId: pid, privateKeyPem: pem)
        let signed = try signer.signToken(now: now)
        cachedToken = signed.token
        cachedExpiresAt = signed.expiresAt
        cachedCredentialHash = fingerprint
        return .jwtBearer(signed.token)
    }
}

struct QWeatherAPIKeyAuthProvider: QWeatherAuthProvider {
    private let keyProvider: @Sendable () -> String?

    init(keychain: VernierKeychainStore = VernierKeychainStore()) {
        self.keyProvider = { keychain.load(.apiKey) }
    }

    init(keyProvider: @escaping @Sendable () -> String?) {
        self.keyProvider = keyProvider
    }

    func currentAuthHeader() async throws -> QWeatherAuthHeader {
        guard let raw = keyProvider()?.trimmingCharacters(in: .whitespacesAndNewlines),
              !raw.isEmpty else {
            throw WeatherProviderError.notConfigured(.qweather)
        }
        return .apiKey(raw)
    }
}
