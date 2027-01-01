import SwiftUI

public struct AuthView: View {
    @ObservedObject var store: FamilyPhoneStore
    public var onSwitchToChildMode: (() -> Void)?

    private enum Mode: String, CaseIterable, Identifiable {
        case signIn = "Sign In"
        case create = "Create Account"
        case join = "Join Family"

        var id: String { rawValue }
    }

    private enum Field: Hashable {
        case identifier
        case password
        case username
        case email
        case phone
        case inviteCode
    }

    @State private var mode: Mode = .signIn
    @State private var identifier: String = ""
    @State private var username: String = ""
    @State private var email: String = ""
    @State private var phone: String = ""
    @State private var inviteCode: String = ""
    @State private var passphrase: String = ""
    @State private var showRecoverySheet: Bool = false
    @State private var recoveryIdentifier: String = ""
    @FocusState private var focusedField: Field?

    public init(store: FamilyPhoneStore, onSwitchToChildMode: (() -> Void)? = nil) {
        self.store = store
        self.onSwitchToChildMode = onSwitchToChildMode
    }

    public var body: some View {
        ZStack {
            FamilyTheme.background
                .ignoresSafeArea()

            ScrollView {
                VStack(spacing: 20) {
                    headerCard

                    if let banner = store.banner, !banner.isEmpty {
                        bannerCallout(banner)
                    }

                    VStack(spacing: 18) {
                        Picker("Account action", selection: $mode) {
                            ForEach(Mode.allCases) { item in
                                Text(item.rawValue).tag(item)
                            }
                        }
                        .pickerStyle(.segmented)
                        .onChange(of: mode) { _, _ in
                            store.banner = nil
                            passphrase = ""
                        }

                        switch mode {
                        case .signIn:
                            signInForm
                        case .create:
                            createAccountForm
                        case .join:
                            joinFamilyForm
                        }
                    }
                    .padding(20)
                    .background(FamilyTheme.surface)
                    .overlay(
                        RoundedRectangle(cornerRadius: 20, style: .continuous)
                            .stroke(FamilyTheme.border, lineWidth: 1)
                    )
                    .clipShape(RoundedRectangle(cornerRadius: 20, style: .continuous))
                    .shadow(color: Color.black.opacity(0.04), radius: 10, x: 0, y: 4)

                    if let onSwitch = onSwitchToChildMode {
                        Button(action: onSwitch) {
                            HStack(spacing: 6) {
                                Image(systemName: "iphone.gen3")
                                    .font(.caption.weight(.semibold))
                                Text("Setting up a child's iPhone?")
                                    .font(.footnote.weight(.semibold))
                            }
                            .foregroundColor(FamilyTheme.primary)
                            .padding(.vertical, 6)
                        }
                    }
                }
                .padding(.horizontal, 18)
                .padding(.vertical, 28)
                .frame(maxWidth: 460)
            }
            .scrollDismissesKeyboard(.interactively)
        }
        .sheet(isPresented: $showRecoverySheet) {
            recoverySheet
        }
    }

    private var headerCard: some View {
        VStack(spacing: 10) {
            ZStack {
                RoundedRectangle(cornerRadius: 18, style: .continuous)
                    .fill(Color.white.opacity(0.14))
                    .frame(width: 64, height: 64)
                Image(systemName: "checkmark.shield.fill")
                    .font(.system(size: 32, weight: .semibold))
                    .foregroundColor(.white)
            }

            Text("Family Phone")
                .font(.title.weight(.bold))
                .foregroundColor(.white)

            Text("Parent Companion")
                .font(.caption.weight(.semibold))
                .padding(.horizontal, 12)
                .padding(.vertical, 4)
                .background(Color.white.opacity(0.16))
                .foregroundColor(.white)
                .clipShape(Capsule())
        }
        .frame(maxWidth: .infinity)
        .padding(.vertical, 28)
        .padding(.horizontal, 20)
        .background(FamilyTheme.primaryFill)
        .clipShape(RoundedRectangle(cornerRadius: 24, style: .continuous))
    }

    private func bannerCallout(_ text: String) -> some View {
        let isInfo = text.lowercased().contains("reset link")
            || text.lowercased().contains("trial started")
            || text.lowercased().contains("joined")
        let bg = isInfo ? FamilyTheme.okBg : FamilyTheme.warnBg
        let fg = isInfo ? FamilyTheme.okFg : FamilyTheme.warnFg
        let icon = isInfo ? "info.circle.fill" : "exclamationmark.triangle.fill"

        return HStack(alignment: .top, spacing: 10) {
            Image(systemName: icon)
                .font(.subheadline)
                .foregroundColor(fg)
                .padding(.top, 1)
            Text(text)
                .font(.footnote.weight(.medium))
                .foregroundColor(fg)
                .frame(maxWidth: .infinity, alignment: .leading)
            Button {
                store.banner = nil
            } label: {
                Image(systemName: "xmark")
                    .font(.caption.weight(.bold))
                    .foregroundColor(fg.opacity(0.8))
            }
            .accessibilityLabel("Dismiss message")
        }
        .padding(14)
        .background(bg)
        .overlay(
            RoundedRectangle(cornerRadius: 14, style: .continuous)
                .stroke(fg.opacity(0.25), lineWidth: 1)
        )
        .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
    }

    private var signInForm: some View {
        VStack(alignment: .leading, spacing: 14) {
            labeledField("Username, email, or phone") {
                TextField("Enter username, email, or phone", text: $identifier)
                    .keyboardType(.emailAddress)
                    .textContentType(.username)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .submitLabel(.next)
                    .focused($focusedField, equals: .identifier)
                    .onSubmit { focusedField = .password }
            }

            labeledField("Passphrase") {
                SecureField("Enter passphrase", text: $passphrase)
                    .textContentType(.password)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .submitLabel(.go)
                    .focused($focusedField, equals: .password)
                    .onSubmit { submitSignIn() }
            }

            submitButton(title: "Sign In", disabled: !canSignIn, action: submitSignIn)

            HStack {
                Spacer()
                Button("Forgot passphrase?") {
                    recoveryIdentifier = identifier.trimmingCharacters(in: .whitespacesAndNewlines)
                    showRecoverySheet = true
                }
                .font(.footnote.weight(.semibold))
                .foregroundColor(FamilyTheme.primary)
                Spacer()
            }
            .padding(.top, 2)
        }
    }

    private var createAccountForm: some View {
        VStack(alignment: .leading, spacing: 14) {
            HStack(spacing: 8) {
                Image(systemName: "sparkles")
                    .foregroundColor(FamilyTheme.primary)
                Text("Starts a 14-day free trial for your household.")
                    .font(.caption.weight(.medium))
                    .foregroundColor(FamilyTheme.muted)
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 8)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(FamilyTheme.primarySoft)
            .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))

            labeledField("Username") {
                TextField("Choose a username", text: $username)
                    .textContentType(.username)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .submitLabel(.next)
                    .focused($focusedField, equals: .username)
                    .onSubmit { focusedField = .email }
            }

            labeledField("Email (optional)") {
                TextField("parent@example.com", text: $email)
                    .keyboardType(.emailAddress)
                    .textContentType(.emailAddress)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .submitLabel(.next)
                    .focused($focusedField, equals: .email)
                    .onSubmit { focusedField = .phone }
            }

            labeledField("Phone (optional)") {
                TextField("+1 555 010 0199", text: $phone)
                    .keyboardType(.phonePad)
                    .textContentType(.telephoneNumber)
                    .submitLabel(.next)
                    .focused($focusedField, equals: .phone)
                    .onSubmit { focusedField = .password }
            }

            labeledField("Passphrase (min 8 characters)") {
                SecureField("Create a passphrase", text: $passphrase)
                    .textContentType(.newPassword)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .submitLabel(.go)
                    .focused($focusedField, equals: .password)
                    .onSubmit { submitCreate() }
            }

            if !passphrase.isEmpty && passphrase.count < 8 {
                Text("Use at least 8 characters.")
                    .font(.caption)
                    .foregroundColor(FamilyTheme.danger)
            }

            submitButton(title: "Create Account", disabled: !canCreate, action: submitCreate)
        }
    }

    private var joinFamilyForm: some View {
        VStack(alignment: .leading, spacing: 14) {
            labeledField("Invite code") {
                TextField("Paste family invite code", text: $inviteCode)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .submitLabel(.next)
                    .focused($focusedField, equals: .inviteCode)
                    .onSubmit { focusedField = .identifier }
            }

            labeledField("Username or email") {
                TextField("Choose a username or email", text: $identifier)
                    .keyboardType(.emailAddress)
                    .textContentType(.username)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .submitLabel(.next)
                    .focused($focusedField, equals: .identifier)
                    .onSubmit { focusedField = .password }
            }

            labeledField("Passphrase") {
                SecureField("Create or enter passphrase", text: $passphrase)
                    .textContentType(.password)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .submitLabel(.go)
                    .focused($focusedField, equals: .password)
                    .onSubmit { submitJoin() }
            }

            submitButton(title: "Join Family", disabled: !canJoin, action: submitJoin)
        }
    }

    private var recoverySheet: some View {
        NavigationStack {
            VStack(alignment: .leading, spacing: 16) {
                Text("Enter the username, email, or phone number linked to your account. If an email is on file, we will send a passphrase reset link.")
                    .font(.subheadline)
                    .foregroundColor(FamilyTheme.muted)

                labeledField("Username, email, or phone") {
                    TextField("Enter username, email, or phone", text: $recoveryIdentifier)
                        .keyboardType(.emailAddress)
                        .textContentType(.username)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                        .submitLabel(.send)
                        .onSubmit { submitRecovery() }
                }

                submitButton(
                    title: "Send Reset Link",
                    disabled: recoveryIdentifier.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty,
                    action: submitRecovery
                )

                Spacer()
            }
            .padding(20)
            .background(FamilyTheme.background)
            .navigationTitle("Forgot Passphrase")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { showRecoverySheet = false }
                }
            }
        }
        .presentationDetents([.medium])
    }

    private func labeledField<Content: View>(_ label: String, @ViewBuilder content: () -> Content) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(label)
                .font(.caption.weight(.semibold))
                .foregroundColor(FamilyTheme.muted)
            content()
                .font(.body)
                .foregroundColor(FamilyTheme.ink)
                .padding(.horizontal, 12)
                .padding(.vertical, 11)
                .background(FamilyTheme.fieldBg)
                .overlay(
                    RoundedRectangle(cornerRadius: 12, style: .continuous)
                        .stroke(FamilyTheme.border, lineWidth: 1)
                )
                .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
        }
    }

    private func submitButton(title: String, disabled: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 8) {
                if store.busy {
                    ProgressView()
                        .tint(.white)
                        .controlSize(.small)
                }
                Text(title)
                    .font(.body.weight(.semibold))
            }
            .frame(maxWidth: .infinity)
            .padding(.vertical, 13)
            .background(disabled || store.busy ? FamilyTheme.primaryFill.opacity(0.45) : FamilyTheme.primaryFill)
            .foregroundColor(.white)
            .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
        }
        .disabled(disabled || store.busy)
        .padding(.top, 4)
    }

    private var canSignIn: Bool {
        !identifier.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && !passphrase.isEmpty
    }

    private var canCreate: Bool {
        !username.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && passphrase.count >= 8
    }

    private var canJoin: Bool {
        !inviteCode.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            && !identifier.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            && !passphrase.isEmpty
    }

    private func submitSignIn() {
        guard canSignIn, !store.busy else { return }
        let id = identifier.trimmingCharacters(in: .whitespacesAndNewlines)
        let pw = passphrase
        Task { await store.login(identifier: id, phrase: pw) }
    }

    private func submitCreate() {
        guard canCreate, !store.busy else { return }
        let name = username.trimmingCharacters(in: .whitespacesAndNewlines)
        let em = email.trimmingCharacters(in: .whitespacesAndNewlines)
        let ph = phone.trimmingCharacters(in: .whitespacesAndNewlines)
        let pw = passphrase
        Task { await store.register(name: name, phrase: pw, email: em, phone: ph) }
    }

    private func submitJoin() {
        guard canJoin, !store.busy else { return }
        let id = identifier.trimmingCharacters(in: .whitespacesAndNewlines)
        let code = inviteCode.trimmingCharacters(in: .whitespacesAndNewlines)
        let pw = passphrase
        Task { await store.join(identifier: id, phrase: pw, code: code) }
    }

    private func submitRecovery() {
        let id = recoveryIdentifier.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !id.isEmpty, !store.busy else { return }
        Task {
            await store.requestRecovery(identifier: id)
            showRecoverySheet = false
        }
    }
}
