import SwiftUI
import UIKit

public struct SettingsTabView: View {
    @ObservedObject var store: FamilyPhoneStore

    @State private var showEditContact = false
    @State private var showPinSheet = false
    @State private var showInviteSheet = false
    @State private var showDeleteSheet = false
    @State private var removeTarget: FamilyMember?
    @State private var copiedInvite = false

    @State private var selectedTimezone = ""
    @State private var selectedTimeFormat = "12h"
    @State private var didSeedPreferences = false

    public init(store: FamilyPhoneStore) {
        self.store = store
    }

    private var state: HouseholdState? { store.state }

    private var timezoneOptions: [String] {
        var list = [
            "America/New_York",
            "America/Chicago",
            "America/Denver",
            "America/Phoenix",
            "America/Los_Angeles",
            "America/Anchorage",
            "Pacific/Honolulu",
        ]
        let current = TimeZone.current.identifier
        if !list.contains(current) {
            list.insert(current, at: 0)
        }
        if let saved = state?.timezone, !saved.isEmpty, !list.contains(saved) {
            list.insert(saved, at: 0)
        }
        if !list.contains("UTC") {
            list.append("UTC")
        }
        return list
    }

    public var body: some View {
        NavigationStack {
            Form {
                if let state {
                    accountSection(state)
                        .listRowBackground(FamilyTheme.surface)

                    if state.isOwner {
                        membersSection(state)
                            .listRowBackground(FamilyTheme.surface)
                    }

                    preferencesSection(state)
                        .listRowBackground(FamilyTheme.surface)
                    familyPlanSection(state)
                        .listRowBackground(FamilyTheme.surface)
                    actionsSection
                        .listRowBackground(FamilyTheme.surface)
                } else {
                    Section {
                        ProgressView("Loading settings…")
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 20)
                    }
                    .listRowBackground(FamilyTheme.surface)
                }
            }
            .scrollContentBackground(.hidden)
            .background(FamilyTheme.background)
            .navigationTitle("Settings")
            .refreshable {
                await store.refresh()
                syncPreferencesFromState()
            }
            .onAppear {
                syncPreferencesFromState()
            }
            .onChange(of: state?.timezone) { _, _ in
                if !didSeedPreferences { syncPreferencesFromState() }
            }
            .onChange(of: state?.timeFormat) { _, _ in
                if !didSeedPreferences { syncPreferencesFromState() }
            }
            .sheet(isPresented: $showEditContact) {
                if let state {
                    EditContactSheet(
                        initialEmail: state.accountEmail,
                        initialPhone: state.accountPhone,
                        busy: store.busy
                    ) { email, phone in
                        let ok = await store.updateAccountContact(email: email, phone: phone)
                        if ok { showEditContact = false }
                    }
                }
            }
            .sheet(isPresented: $showPinSheet) {
                if let state {
                    ParentUnlockPinSheet(
                        store: store,
                        existingInfo: state.myPinInfo
                    )
                }
            }
            .sheet(isPresented: $showInviteSheet) {
                InviteMemberSheet(busy: store.busy) { role, fullName, email, phone in
                    let ok = await store.inviteMember(
                        role: role,
                        fullName: fullName,
                        email: email,
                        phone: phone
                    )
                    if ok { showInviteSheet = false }
                }
            }
            .sheet(isPresented: $showDeleteSheet) {
                DeleteAccountSheet(busy: store.busy) { phrase in
                    let ok = await store.eraseAccount(phrase: phrase)
                    if ok { showDeleteSheet = false }
                }
            }
            .confirmationDialog(
                "Remove \(removeTarget?.name ?? "member")?",
                isPresented: Binding(
                    get: { removeTarget != nil },
                    set: { if !$0 { removeTarget = nil } }
                ),
                titleVisibility: .visible
            ) {
                Button("Remove", role: .destructive) {
                    if let target = removeTarget {
                        removeTarget = nil
                        Task { _ = await store.removeMember(name: target.name) }
                    }
                }
                Button("Cancel", role: .cancel) {
                    removeTarget = nil
                }
            } message: {
                Text("They will lose access to this household immediately.")
            }
        }
        .tint(FamilyTheme.primary)
    }

    // MARK: - Account & Sign-In

    private func accountSection(_ state: HouseholdState) -> some View {
        Section("Account & Sign-In") {
            HStack {
                VStack(alignment: .leading, spacing: 2) {
                    Text(state.user.isEmpty ? "Parent Account" : state.user)
                        .font(.headline)
                        .foregroundColor(FamilyTheme.ink)
                    Text(roleLabel(state.role))
                        .font(.caption)
                        .foregroundColor(FamilyTheme.muted)
                }
                Spacer()
                Button("Edit") {
                    showEditContact = true
                }
                .font(.subheadline.weight(.semibold))
                .foregroundColor(FamilyTheme.primary)
            }
            .padding(.vertical, 2)

            LabeledContent("Email") {
                Text(state.accountEmail.isEmpty ? "Not set" : state.accountEmail)
                    .foregroundColor(state.accountEmail.isEmpty ? FamilyTheme.muted : FamilyTheme.ink)
                    .multilineTextAlignment(.trailing)
            }
            LabeledContent("Phone") {
                Text(state.accountPhone.isEmpty ? "Not set" : state.accountPhone)
                    .foregroundColor(state.accountPhone.isEmpty ? FamilyTheme.muted : FamilyTheme.ink)
                    .multilineTextAlignment(.trailing)
            }
            if state.role == "owner" || state.role == "parent" {
                let pinInfo = state.myPinInfo
                HStack {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("Parent Unlock PIN")
                            .foregroundColor(FamilyTheme.ink)
                        Text(pinInfo.map { $0.pinKind == "password" ? "Set (Password) · syncs to kids' phones" : "Set (PIN) · syncs to kids' phones" } ?? "Not set · unlocks any kid's phone offline")
                            .font(.caption)
                            .foregroundColor(FamilyTheme.muted)
                    }
                    Spacer()
                    Button(pinInfo == nil ? "Set" : "Change") {
                        showPinSheet = true
                    }
                    .font(.subheadline.weight(.semibold))
                    .foregroundColor(FamilyTheme.primary)
                }
            }
        }
    }

    // MARK: - Co-Parents & Family Viewers

    private func membersSection(_ state: HouseholdState) -> some View {
        let inviteCode = store.lastInviteCode ?? state.lastInvitationCode ?? ""
        return Section {
            if state.members.isEmpty {
                Text("No co-parents or family viewers added yet.")
                    .font(.subheadline)
                    .foregroundColor(FamilyTheme.muted)
            } else {
                ForEach(state.members) { member in
                    HStack(alignment: .center, spacing: 10) {
                        VStack(alignment: .leading, spacing: 3) {
                            HStack(spacing: 6) {
                                Text(member.fullName.isEmpty ? member.name : member.fullName)
                                    .font(.subheadline.weight(.semibold))
                                    .foregroundColor(FamilyTheme.ink)
                                if state.parentPinStatus[member.name]?.hasPin == true {
                                    StatusPill("PIN", kind: "ok")
                                }
                            }
                            let subtitleParts = [member.name, roleLabel(member.role), member.email, member.phone]
                                .filter { !$0.isEmpty }
                            Text(subtitleParts.joined(separator: " · "))
                                .font(.caption)
                                .foregroundColor(FamilyTheme.muted)
                            if member.inviteExpires > 0 {
                                StatusPill("Invite pending", kind: "warn")
                                    .padding(.top, 2)
                            }
                        }
                        Spacer()
                        if member.role != "owner" {
                            Button("Remove", role: .destructive) {
                                removeTarget = member
                            }
                            .font(.caption.weight(.semibold))
                            .buttonStyle(.borderless)
                            .disabled(store.busy)
                        }
                    }
                    .padding(.vertical, 2)
                }
            }

            if !inviteCode.isEmpty {
                VStack(alignment: .leading, spacing: 8) {
                    Text("One-use invite code")
                        .font(.caption.weight(.semibold))
                        .foregroundColor(FamilyTheme.muted)
                    HStack {
                        Text(inviteCode)
                            .font(.system(.body, design: .monospaced).weight(.semibold))
                            .foregroundColor(FamilyTheme.primary)
                            .textSelection(.enabled)
                        Spacer()
                        Button {
                            UIPasteboard.general.string = inviteCode
                            copiedInvite = true
                            Task {
                                try? await Task.sleep(nanoseconds: 2_000_000_000)
                                copiedInvite = false
                            }
                        } label: {
                            Label(copiedInvite ? "Copied" : "Copy", systemImage: copiedInvite ? "checkmark" : "doc.on.doc")
                                .font(.caption.weight(.semibold))
                        }
                        .buttonStyle(.bordered)
                        .tint(FamilyTheme.primary)
                    }
                }
                .padding(.vertical, 4)
            }

            Button {
                showInviteSheet = true
            } label: {
                Label("Invite Co-Parent or Viewer", systemImage: "person.badge.plus")
                    .font(.subheadline.weight(.semibold))
                    .foregroundColor(FamilyTheme.primary)
            }
            .disabled(store.busy)
        } header: {
            Text("Co-Parents & Family Viewers")
        }
    }

    // MARK: - Household Preferences

    private func preferencesSection(_ state: HouseholdState) -> some View {
        let effectiveSavedTz = state.timezone.isEmpty ? TimeZone.current.identifier : state.timezone
        let dirty = selectedTimezone != effectiveSavedTz || selectedTimeFormat != state.timeFormat

        return Section("Household Preferences") {
            Picker("Timezone", selection: $selectedTimezone) {
                ForEach(timezoneOptions, id: \.self) { tz in
                    Text(tz.replacingOccurrences(of: "_", with: " ")).tag(tz)
                }
            }
            .disabled(!state.canEdit || store.busy)

            VStack(alignment: .leading, spacing: 8) {
                Text("Clock Format")
                    .font(.subheadline)
                    .foregroundColor(FamilyTheme.ink)
                Picker("Clock Format", selection: $selectedTimeFormat) {
                    Text("12-hour").tag("12h")
                    Text("24-hour").tag("24h")
                }
                .pickerStyle(.segmented)
                .disabled(!state.canEdit || store.busy)
            }
            .padding(.vertical, 2)

            if state.canEdit && dirty {
                Button {
                    Task {
                        _ = await store.updatePreferences(
                            timezone: selectedTimezone,
                            timeFormat: selectedTimeFormat
                        )
                    }
                } label: {
                    Text("Save Preferences")
                        .font(.subheadline.weight(.semibold))
                        .frame(maxWidth: .infinity)
                        .foregroundColor(FamilyTheme.primary)
                }
                .disabled(store.busy)
            }
        }
    }

    // MARK: - Family Plan (Read-Only — Apple Guideline 3.1.1 Compliant)

    private func familyPlanSection(_ state: HouseholdState) -> some View {
        Section("Family Plan") {
            VStack(alignment: .leading, spacing: 6) {
                Text(FamilyPhoneHelpers.formatPlanHeadline(state.plan))
                    .font(.subheadline.weight(.semibold))
                    .foregroundColor(FamilyTheme.ink)

                if let owner = state.plan?.ownerDisplay, !owner.isEmpty {
                    Text("Plan owner: \(owner)")
                        .font(.caption)
                        .foregroundColor(FamilyTheme.muted)
                }

                Text("Managed with your Family Phone household account.")
                    .font(.caption)
                    .foregroundColor(FamilyTheme.muted)
                    .padding(.top, 2)
            }
            .padding(.vertical, 4)
        }
    }

    // MARK: - Sign Out & Delete Account (Apple Guideline 5.1.1)

    private var actionsSection: some View {
        Section {
            Button {
                Task { await store.logout() }
            } label: {
                Text("Sign Out")
                    .font(.body.weight(.semibold))
                    .foregroundColor(FamilyTheme.ink)
                    .frame(maxWidth: .infinity, alignment: .center)
            }
            .disabled(store.busy)

            Button(role: .destructive) {
                showDeleteSheet = true
            } label: {
                Text("Delete Account")
                    .font(.body.weight(.semibold))
                    .frame(maxWidth: .infinity, alignment: .center)
            }
            .disabled(store.busy)
        }
    }

    private func syncPreferencesFromState() {
        guard let state else { return }
        selectedTimezone = state.timezone.isEmpty ? TimeZone.current.identifier : state.timezone
        selectedTimeFormat = state.timeFormat == "24h" ? "24h" : "12h"
        didSeedPreferences = true
    }

    private func roleLabel(_ role: String) -> String {
        switch role.lowercased() {
        case "owner": return "Owner"
        case "viewer": return "Family Viewer"
        default: return "Co-Parent"
        }
    }
}

// MARK: - Edit Contact Sheet

private struct EditContactSheet: View {
    let initialEmail: String
    let initialPhone: String
    let busy: Bool
    let onSave: (String, String) async -> Void

    @Environment(\.dismiss) private var dismiss
    @State private var email: String = ""
    @State private var phone: String = ""

    var body: some View {
        NavigationStack {
            Form {
                Section("Contact Details") {
                    TextField("Email address", text: $email)
                        .keyboardType(.emailAddress)
                        .textContentType(.emailAddress)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()

                    TextField("Mobile phone", text: $phone)
                        .keyboardType(.phonePad)
                        .textContentType(.telephoneNumber)
                }
            }
            .navigationTitle("Edit Contact")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Save") {
                        Task {
                            await onSave(
                                email.trimmingCharacters(in: .whitespacesAndNewlines),
                                phone.trimmingCharacters(in: .whitespacesAndNewlines)
                            )
                        }
                    }
                    .disabled(busy)
                }
            }
            .onAppear {
                email = initialEmail
                phone = initialPhone
            }
        }
        .tint(FamilyTheme.primary)
        .presentationDetents([.medium])
    }
}

// MARK: - Invite Member Sheet

private struct InviteMemberSheet: View {
    let busy: Bool
    let onInvite: (String, String, String, String) async -> Void

    @Environment(\.dismiss) private var dismiss
    @State private var fullName = ""
    @State private var email = ""
    @State private var phone = ""
    @State private var role = "parent"

    var body: some View {
        NavigationStack {
            Form {
                Section("Person") {
                    TextField("Full name", text: $fullName)
                        .textContentType(.name)
                    TextField("Email address", text: $email)
                        .keyboardType(.emailAddress)
                        .textContentType(.emailAddress)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                    TextField("Phone number", text: $phone)
                        .keyboardType(.phonePad)
                        .textContentType(.telephoneNumber)
                }

                Section("Role") {
                    Picker("Role", selection: $role) {
                        Text("Co-Parent").tag("parent")
                        Text("Family Viewer").tag("viewer")
                    }
                    .pickerStyle(.segmented)

                    Text(
                        role == "viewer"
                            ? "Viewers can check phone status and location without changing rules or approving requests."
                            : "Co-Parents can edit rules, approve requests, and dismiss school alerts."
                    )
                    .font(.caption)
                    .foregroundColor(FamilyTheme.muted)
                }
            }
            .navigationTitle("Invite Member")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Create Invite") {
                        Task {
                            await onInvite(
                                role,
                                fullName.trimmingCharacters(in: .whitespacesAndNewlines),
                                email.trimmingCharacters(in: .whitespacesAndNewlines),
                                phone.trimmingCharacters(in: .whitespacesAndNewlines)
                            )
                        }
                    }
                    .disabled(busy)
                }
            }
        }
        .tint(FamilyTheme.primary)
        .presentationDetents([.medium, .large])
    }
}

// MARK: - Delete Account Sheet

private struct DeleteAccountSheet: View {
    let busy: Bool
    let onConfirm: (String) async -> Void

    @Environment(\.dismiss) private var dismiss
    @State private var phrase = ""

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    Text("Deleting your account permanently removes your household profile and signs you out of this device. Enter your account password to confirm.")
                        .font(.subheadline)
                        .foregroundColor(FamilyTheme.muted)
                }
                Section("Confirm Password") {
                    SecureField(text: $phrase, prompt: Text("Account password").foregroundColor(FamilyTheme.muted)) {
                        EmptyView()
                    }
                    .foregroundColor(FamilyTheme.ink)
                        .textContentType(.password)
                        .autocorrectionDisabled()
                        .textInputAutocapitalization(.never)
                }
                Section {
                    Button(role: .destructive) {
                        Task { await onConfirm(phrase) }
                    } label: {
                        Text("Permanently Delete Account")
                            .font(.subheadline.weight(.semibold))
                            .frame(maxWidth: .infinity, alignment: .center)
                    }
                    .disabled(busy || phrase.count < 8)
                }
            }
            .navigationTitle("Delete Account")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { dismiss() }
                }
            }
        }
        .tint(FamilyTheme.primary)
        .presentationDetents([.medium])
    }
}

// MARK: - Per-Parent Unlock PIN Sheet

private struct ParentUnlockPinSheet: View {
    @ObservedObject var store: FamilyPhoneStore
    let existingInfo: ParentPinInfo?
    @Environment(\.dismiss) private var dismiss

    @State private var usePassword = false
    @State private var newCode = ""
    @State private var confirmCode = ""
    @State private var phrase = ""
    @State private var errorText: String?

    var body: some View {
        NavigationStack {
            Form {
                if let err = errorText {
                    Section {
                        HStack(alignment: .top, spacing: 8) {
                            Image(systemName: "exclamationmark.triangle.fill")
                                .foregroundColor(FamilyTheme.danger)
                            Text(err)
                                .font(.footnote.weight(.medium))
                                .foregroundColor(FamilyTheme.danger)
                        }
                    }
                    .listRowBackground(FamilyTheme.dangerSoft)
                }

                Section {
                    Picker("Type", selection: $usePassword) {
                        Text("PIN (4–16 digits)").tag(false)
                        Text("Password").tag(true)
                    }
                    .pickerStyle(.segmented)
                    .onChange(of: usePassword) { _, _ in
                        newCode = ""
                        confirmCode = ""
                        errorText = nil
                    }

                    SecureField(
                        text: $newCode,
                        prompt: Text(usePassword ? "New password" : "New 4–16 digit PIN").foregroundColor(FamilyTheme.muted)
                    ) {
                        EmptyView()
                    }
                    .foregroundColor(FamilyTheme.ink)
                    .keyboardType(usePassword ? .default : .numberPad)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    SecureField(
                        text: $confirmCode,
                        prompt: Text(usePassword ? "Confirm password" : "Confirm PIN").foregroundColor(FamilyTheme.muted)
                    ) {
                        EmptyView()
                    }
                    .foregroundColor(FamilyTheme.ink)
                        .keyboardType(usePassword ? .default : .numberPad)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                } header: {
                    Text("Your Personal Unlock Code")
                } footer: {
                    Text("Every parent in your household can set their own PIN. All parents' PINs sync automatically to every paired kid's phone for offline unlock.")
                }
                .listRowBackground(FamilyTheme.surface)

                Section("Confirm with Account Password") {
                    SecureField(text: $phrase, prompt: Text("Enter your password").foregroundColor(FamilyTheme.muted)) {
                        EmptyView()
                    }
                    .foregroundColor(FamilyTheme.ink)
                        .textContentType(.password)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                        .submitLabel(.done)
                        .onSubmit { savePin() }
                }
                .listRowBackground(FamilyTheme.surface)

                if existingInfo != nil {
                    Section {
                        Button(role: .destructive) {
                            removePin()
                        } label: {
                            HStack {
                                Spacer()
                                Text("Remove My PIN")
                                    .fontWeight(.semibold)
                                Spacer()
                            }
                        }
                        .disabled(phrase.isEmpty || store.busy)
                    }
                    .listRowBackground(FamilyTheme.surface)
                }
            }
            .scrollContentBackground(.hidden)
            .background(FamilyTheme.background)
            .navigationTitle(existingInfo == nil ? "Set Unlock PIN" : "Change Unlock PIN")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(action: savePin) {
                        if store.busy {
                            ProgressView().controlSize(.small)
                        } else {
                            Text("Save").fontWeight(.semibold)
                        }
                    }
                    .disabled(newCode.count < 4 || confirmCode.count < 4 || phrase.isEmpty || store.busy)
                }
            }
            .onAppear {
                if existingInfo?.pinKind == "password" {
                    usePassword = true
                }
            }
        }
        .tint(FamilyTheme.primary)
        .presentationDetents([.large])
    }

    private func triggerHaptic(_ type: UINotificationFeedbackGenerator.FeedbackType) {
        let gen = UINotificationFeedbackGenerator()
        gen.prepare()
        gen.notificationOccurred(type)
    }

    private func savePin() {
        let trimmed = newCode.trimmingCharacters(in: .whitespacesAndNewlines)
        let confirm = confirmCode.trimmingCharacters(in: .whitespacesAndNewlines)
        if usePassword {
            guard (4...64).contains(trimmed.count), trimmed.contains(where: \.isLetter) else {
                errorText = "Password must be 4–64 characters and include a letter."
                return
            }
        } else {
            guard (4...16).contains(trimmed.count), trimmed.allSatisfy(\.isNumber) else {
                errorText = "PIN must be 4–16 digits."
                return
            }
        }
        guard trimmed == confirm else {
            errorText = "Codes do not match."
            return
        }
        guard !phrase.isEmpty, !store.busy else { return }
        errorText = nil
        let pw = phrase
        Task {
            let ok = await store.setParentPin(value: trimmed, isPassword: usePassword, phrase: pw)
            if ok {
                triggerHaptic(.success)
                dismiss()
            } else {
                triggerHaptic(.error)
                errorText = store.banner ?? "Could not save Unlock PIN. Check your password and try again."
            }
        }
    }

    private func removePin() {
        guard !phrase.isEmpty, !store.busy else {
            errorText = "Enter your account password to remove your PIN."
            return
        }
        errorText = nil
        let pw = phrase
        Task {
            let ok = await store.clearParentPin(phrase: pw)
            if ok {
                triggerHaptic(.success)
                dismiss()
            } else {
                triggerHaptic(.error)
                errorText = store.banner ?? "Could not remove PIN. Check your password and try again."
            }
        }
    }
}
