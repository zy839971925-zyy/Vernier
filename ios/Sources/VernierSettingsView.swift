import SwiftUI

struct VernierSettings: View {
    @Bindable var store: WeatherStore

    @Environment(\.dismiss) private var dismiss
    @AppStorage("vernier.motion") private var motion = true
    @AppStorage("vernier.ambientMotion") private var ambientMotion = true
    @AppStorage("vernier.thunderFlash") private var thunderFlash = true
    @AppStorage("vernier.matrixType") private var matrixType = true
    @AppStorage("vernier.feedback") private var feedback = true
    @AppStorage("vernier.glass") private var glass = true
    @AppStorage("vernier.glassLevel") private var glassLevel = "soft"
    @AppStorage("vernier.sky") private var sky = true
    @AppStorage("vernier.theme") private var theme = "system"
    @AppStorage("vernier.units") private var units = "c"

    @State private var hostInput = ""
    @State private var apiKeyInput = ""
    @State private var jwtKeyIdInput = ""
    @State private var jwtProjectIdInput = ""
    @State private var jwtPrivateKeyInput = ""
    @State private var editingApiKey = false
    @State private var editingJwt = false
    @State private var credentialError: String?
    @State private var credentialNotice: String?
    @State private var isTestingConnection = false
    @State private var connectionTestResult: ProviderConnectionTestResult?
    @State private var reconfigureTask: Task<Void, Never>?
    @State private var testTask: Task<Void, Never>?

    private var settings: VernierSharedSettings { store.settings }

    private var hostValidation: Result<String, QWeatherHostValidationError> {
        QWeatherHostValidator.validateAndNormalize(hostInput)
    }

    var body: some View {
        @Bindable var bindableSettings = store.settings

        NavigationStack {
            Form {
                Section("外观") {
                    Toggle("随天气和时段变化的天空", isOn: $sky)
                    Picker("主题", selection: $theme) {
                        Text("跟随系统").tag("system")
                        Text("浅色").tag("light")
                        Text("深色").tag("dark")
                    }
                    .disabled(sky)
                    Picker("玻璃材质", selection: Binding(
                        get: { glass ? glassLevel : "solid" },
                        set: { level in
                            glass = level != "solid"
                            if glass { glassLevel = level }
                        }
                    )) {
                        Text("实色").tag("solid")
                        Text("柔和").tag("soft")
                        Text("通透").tag("clear")
                    }
                    Toggle("过渡动画", isOn: $motion)
                    Toggle("全屏天气动效", isOn: $ambientMotion).disabled(!motion || !sky)
                    Toggle("雷暴云内闪光", isOn: $thunderFlash).disabled(!motion || !sky || !ambientMotion)
                    Toggle("点阵温度字体", isOn: $matrixType)
                }

                Section("交互和单位") {
                    Toggle("触觉反馈", isOn: $feedback)
                    Picker("温度单位", selection: $units) {
                        Text("摄氏度").tag("c")
                        Text("华氏度").tag("f")
                    }
                }

                Section {
                    Picker("主数据源模式", selection: $bindableSettings.dataSourceMode) {
                        Text("Open-Meteo（默认）").tag(WeatherDataSourceMode.openMeteoOnly)
                        Text("和风天气优先").tag(WeatherDataSourceMode.qweatherPrimary)
                        Text("混合补充（Open-Meteo + 和风预警/临近）").tag(WeatherDataSourceMode.hybridSupplement)
                    }

                    if settings.dataSourceMode != .openMeteoOnly {
                        VStack(alignment: .leading, spacing: 6) {
                            TextField("专属 API Host (如 abcxyz.qweatherapi.com)", text: $hostInput)
                                .textInputAutocapitalization(.never)
                                .autocorrectionDisabled()
                                .keyboardType(.URL)
                                .onSubmit { commitHostIfValid() }

                            hostStatusBadge
                        }

                        Picker("鉴权方式", selection: $bindableSettings.qweatherAuthMode) {
                            Text("API Key").tag(QWeatherAuthMode.apiKey)
                            Text("JWT (Ed25519)").tag(QWeatherAuthMode.jwtEd25519)
                        }

                        credentialsSection

                        Picker("自动刷新策略", selection: $bindableSettings.refreshPolicy) {
                            Text("每 15 分钟").tag(WeatherRefreshPolicy.minutes15)
                            Text("每 30 分钟").tag(WeatherRefreshPolicy.minutes30)
                            Text("每 60 分钟").tag(WeatherRefreshPolicy.minutes60)
                            Text("仅手动刷新").tag(WeatherRefreshPolicy.manualOnly)
                        }

                        testConnectionRow
                    }
                } header: {
                    Text("气象数据源")
                } footer: {
                    if settings.dataSourceMode == .openMeteoOnly {
                        Text("默认使用 Open-Meteo 与 RainViewer，无需任何密钥即可使用。")
                    } else {
                        Text("所有 API Key 与 Ed25519 私钥均通过系统钥匙串加密保存，绝不会写入日志或 URL 查询参数。")
                    }
                }

                Section("数据来源与归属") {
                    if let provenance = store.provenance {
                        LabeledContent("当前主源", value: provenance.displayName)
                        if let note = provenance.resolutionNote, !note.isEmpty {
                            Text(note)
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                    }
                    if let fallback = store.fallbackNotice, !fallback.isEmpty {
                        Label(fallback, systemImage: "exclamationmark.triangle")
                            .font(.caption)
                            .foregroundStyle(.orange)
                    }
                    Link("天气与空气质量 · Open-Meteo", destination: URL(string: "https://open-meteo.com/")!)
                    Link("实况雷达 · RainViewer", destination: URL(string: "https://www.rainviewer.com/")!)
                    Link("和风天气开发者平台 · QWeather", destination: URL(string: "https://dev.qweather.com/")!)
                }
            }
            .navigationTitle("设置")
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") {
                        commitHostIfValid()
                        dismiss()
                    }
                }
            }
            .onAppear {
                hostInput = settings.qweatherHost
                settings.refreshKeychainStatus()
            }
            .onChange(of: hostInput) { _, _ in
                commitHostIfValid()
                connectionTestResult = nil
            }
            .onChange(of: settings.dataSourceMode) { _, _ in
                connectionTestResult = nil
                triggerReconfigure()
            }
            .onChange(of: settings.qweatherAuthMode) { _, _ in
                credentialError = nil
                credentialNotice = nil
                connectionTestResult = nil
            }
            .onDisappear {
                testTask?.cancel()
                reconfigureTask?.cancel()
            }
        }
    }

    @ViewBuilder
    private var hostStatusBadge: some View {
        switch hostValidation {
        case .success(let normalized):
            Label("Host 有效：\(normalized)", systemImage: "checkmark.seal.fill")
                .font(.caption)
                .foregroundStyle(.green)
        case .failure(let error):
            if hostInput.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                Label("请填写专属 *.qweatherapi.com 域名（不含 https://）", systemImage: "info.circle")
                    .font(.caption)
                    .foregroundStyle(.secondary)
            } else {
                Label(error.errorDescription ?? "Host 格式无效", systemImage: "exclamationmark.circle.fill")
                    .font(.caption)
                    .foregroundStyle(.orange)
            }
        }
    }

    @ViewBuilder
    private var credentialsSection: some View {
        if settings.qweatherAuthMode == .apiKey {
            if settings.hasApiKey && !editingApiKey {
                HStack {
                    Label("API Key 已安全存储在钥匙串", systemImage: "lock.shield.fill")
                        .font(.subheadline)
                        .foregroundStyle(.green)
                    Spacer()
                    Button("更换") {
                        editingApiKey = true
                        credentialError = nil
                        credentialNotice = nil
                    }
                    .font(.caption.weight(.semibold))
                }
                Button("清除 API Key", role: .destructive) {
                    try? settings.saveQWeatherApiKey("")
                    apiKeyInput = ""
                    editingApiKey = false
                    connectionTestResult = nil
                    credentialNotice = "已清除钥匙串中的 API Key"
                    triggerReconfigure()
                }
                .font(.subheadline)
            } else {
                SecureField("输入 X-QW-Api-Key", text: $apiKeyInput)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()

                HStack {
                    Button("保存到钥匙串") {
                        saveApiKey()
                    }
                    .disabled(apiKeyInput.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)

                    if editingApiKey {
                        Spacer()
                        Button("取消") {
                            apiKeyInput = ""
                            editingApiKey = false
                            credentialError = nil
                        }
                        .foregroundStyle(.secondary)
                    }
                }
            }
        } else {
            if settings.hasJwtCredentials && !editingJwt {
                HStack {
                    Label("Ed25519 JWT 凭据已安全存储在钥匙串", systemImage: "lock.shield.fill")
                        .font(.subheadline)
                        .foregroundStyle(.green)
                    Spacer()
                    Button("更换") {
                        editingJwt = true
                        credentialError = nil
                        credentialNotice = nil
                    }
                    .font(.caption.weight(.semibold))
                }
                Button("清除 JWT 凭据", role: .destructive) {
                    settings.clearQWeatherCredentials()
                    jwtKeyIdInput = ""
                    jwtProjectIdInput = ""
                    jwtPrivateKeyInput = ""
                    editingJwt = false
                    connectionTestResult = nil
                    credentialNotice = "已清除全部和风凭据"
                    triggerReconfigure()
                }
                .font(.subheadline)
            } else {
                SecureField("凭据 ID (Key ID / kid)", text: $jwtKeyIdInput)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                SecureField("项目 ID (Project ID / sub)", text: $jwtProjectIdInput)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                SecureField("Ed25519 私钥 (PKCS#8 PEM)", text: $jwtPrivateKeyInput)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()

                HStack {
                    Button("保存 JWT 到钥匙串") {
                        saveJwtCredentials()
                    }
                    .disabled(
                        jwtKeyIdInput.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                            || jwtProjectIdInput.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                            || jwtPrivateKeyInput.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                    )

                    if editingJwt {
                        Spacer()
                        Button("取消") {
                            jwtKeyIdInput = ""
                            jwtProjectIdInput = ""
                            jwtPrivateKeyInput = ""
                            editingJwt = false
                            credentialError = nil
                        }
                        .foregroundStyle(.secondary)
                    }
                }
            }
        }

        if let credentialError {
            Label(credentialError, systemImage: "xmark.octagon.fill")
                .font(.caption)
                .foregroundStyle(.red)
        } else if let credentialNotice {
            Label(credentialNotice, systemImage: "checkmark.circle.fill")
                .font(.caption)
                .foregroundStyle(.green)
        }
    }

    @ViewBuilder
    private var testConnectionRow: some View {
        Button {
            runConnectionTest()
        } label: {
            HStack {
                Text("测试连接")
                Spacer()
                if isTestingConnection {
                    ProgressView()
                        .controlSize(.small)
                } else {
                    Image(systemName: "antenna.radiowaves.left.and.right")
                        .foregroundStyle(.secondary)
                }
            }
        }
        .disabled(isTestingConnection || !settings.isQWeatherConfigured)

        if let result = connectionTestResult {
            VStack(alignment: .leading, spacing: 8) {
                HStack(spacing: 8) {
                    Image(systemName: result.ok ? "checkmark.circle.fill" : "exclamationmark.triangle.fill")
                        .foregroundStyle(result.ok ? .green : .red)
                    Text(result.ok ? "连接成功" : "连接失败")
                        .font(.subheadline.weight(.semibold))
                    Spacer()
                    if let status = result.httpStatus {
                        Text("HTTP \(status)")
                            .font(.caption2.monospacedDigit())
                            .foregroundStyle(.secondary)
                    }
                    Text("\(result.latencyMs) ms")
                        .font(.caption2.monospacedDigit())
                        .foregroundStyle(.secondary)
                }

                Text(result.message)
                    .font(.caption)
                    .foregroundStyle(.secondary)

                if !result.capabilities.isEmpty {
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 6) {
                            ForEach(result.capabilities, id: \.self) { cap in
                                Text(cap)
                                    .font(.caption2.weight(.medium))
                                    .padding(.horizontal, 8)
                                    .padding(.vertical, 3)
                                    .background(Color.primary.opacity(0.08), in: Capsule())
                            }
                        }
                    }
                }
            }
            .padding(.vertical, 4)
        }
    }

    private func commitHostIfValid() {
        let result = settings.saveQWeatherHost(hostInput)
        if case .success(let normalized) = result, normalized != hostInput {
            hostInput = normalized
        }
    }

    private func saveApiKey() {
        credentialError = nil
        credentialNotice = nil
        do {
            try settings.saveQWeatherApiKey(apiKeyInput)
            apiKeyInput = ""
            editingApiKey = false
            connectionTestResult = nil
            credentialNotice = "已安全存储 API Key 到系统钥匙串"
            triggerReconfigure()
        } catch {
            credentialError = error.localizedDescription
        }
    }

    private func saveJwtCredentials() {
        credentialError = nil
        credentialNotice = nil
        do {
            try settings.saveQWeatherJwtCredentials(
                keyId: jwtKeyIdInput,
                projectId: jwtProjectIdInput,
                privateKeyPem: jwtPrivateKeyInput
            )
            jwtKeyIdInput = ""
            jwtProjectIdInput = ""
            jwtPrivateKeyInput = ""
            editingJwt = false
            connectionTestResult = nil
            credentialNotice = "Ed25519 JWT 凭据已验证并安全存储"
            triggerReconfigure()
        } catch {
            credentialError = error.localizedDescription
        }
    }

    private func runConnectionTest() {
        commitHostIfValid()
        testTask?.cancel()
        isTestingConnection = true
        connectionTestResult = nil
        testTask = Task {
            let result = await store.testQWeatherConnection()
            guard !Task.isCancelled else { return }
            isTestingConnection = false
            connectionTestResult = result
        }
    }

    private func triggerReconfigure() {
        reconfigureTask?.cancel()
        reconfigureTask = Task {
            await store.reconfigureProvider()
        }
    }
}
