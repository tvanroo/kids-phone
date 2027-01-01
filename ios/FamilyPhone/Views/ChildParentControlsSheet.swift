import SwiftUI

#if canImport(FamilyControls)
import FamilyControls
#endif

// MARK: - Offline Parent PIN Unlock Sheet

public struct ChildParentUnlockSheet: View {
    @ObservedObject var childStore: ChildModeStore
    public let onUnlocked: () -> Void
    @Environment(\.dismiss) private var dismiss

    @State private var passcodeInput: String = ""
    @State private var errorText: String?
    @State private var verifying: Bool = false

    public init(childStore: ChildModeStore, onUnlocked: @escaping () -> Void) {
        self.childStore = childStore
        self.onUnlocked = onUnlocked
    }

    public var body: some View {
        NavigationStack {
            Form {
                Section {
                    SecureField(
                        text: $passcodeInput,
                        prompt: Text(ChildKeychainStore.anyParentUsesPassword ? "Parent PIN or password" : "Parent PIN").foregroundColor(FamilyTheme.muted)
                    ) {
                        EmptyView()
                    }
                    .foregroundColor(FamilyTheme.ink)
                    .keyboardType(ChildKeychainStore.anyParentUsesPassword ? .default : .numberPad)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .disabled(verifying)
                } header: {
                    Text("Enter Parent Unlock Code")
                } footer: {
                    Text("Enter any parent's Family Phone unlock PIN (works offline).")
                }

                if let err = errorText {
                    Section {
                        Text(err)
                            .font(.footnote)
                            .foregroundColor(FamilyTheme.danger)
                    }
                }
            }
            .navigationTitle("Parent Unlock")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { dismiss() }
                        .disabled(verifying)
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button {
                        guard !verifying, passcodeInput.count >= 4 else { return }
                        let candidate = passcodeInput
                        verifying = true
                        errorText = nil
                        Task {
                            let res = await childStore.unlockOfflineWithPinAsync(candidateCode: candidate, minutes: 15)
                            verifying = false
                            if res.ok {
                                passcodeInput = ""
                                errorText = nil
                                onUnlocked()
                            } else {
                                errorText = res.error ?? "Incorrect Parent Unlock PIN."
                            }
                        }
                    } label: {
                        if verifying {
                            ProgressView()
                                .controlSize(.small)
                        } else {
                            Text("Unlock")
                                .fontWeight(.semibold)
                        }
                    }
                    .disabled(passcodeInput.count < 4 || verifying)
                }
            }
            .onChange(of: childStore.snapshot?.parentModeUntil ?? 0) { _, _ in
                if childStore.isInParentMode {
                    passcodeInput = ""
                    errorText = nil
                    onUnlocked()
                }
            }
        }
        .presentationDetents([.medium])
    }
}

// MARK: - Parent Controls Sheet (On Child's iPhone)

public struct ChildParentControlsSheet: View {
    @ObservedObject var childStore: ChildModeStore
    @ObservedObject private var screenTime: ScreenTimeManager
    @ObservedObject private var locationManager: ChildLocationManager
    @Environment(\.dismiss) private var dismiss

    @State private var showLocationDisclosure: Bool = false
    @State private var confirmUnpair: Bool = false
    @State private var selectedPolicyForPicker: SharedWeeklyPolicy?

    public init(childStore: ChildModeStore) {
        self.childStore = childStore
        self.screenTime = childStore.screenTimeManager
        self.locationManager = childStore.locationManager
    }

    public var body: some View {
        NavigationStack {
            Form {
                if !childStore.hasLocalPin {
                    Section {
                        HStack(alignment: .top, spacing: 8) {
                            Image(systemName: "info.circle.fill")
                                .foregroundColor(FamilyTheme.primary)
                            Text("No parent PIN set — set yours in the Parent App under Settings → Account & Sign-In.")
                                .font(.footnote)
                                .foregroundColor(FamilyTheme.ink)
                        }
                    }
                    .listRowBackground(FamilyTheme.primarySoft)
                }

                Section("Screen Time Authorization") {
                    HStack {
                        Text("Status")
                        Spacer()
                        StatusPill(
                            screenTime.isAuthorized ? "Authorized (\(screenTime.authMode))" : screenTime.authStatus,
                            kind: screenTime.isAuthorized ? "ok" : "warn"
                        )
                    }

                    Button {
                        Task {
                            let ok = await screenTime.requestAuthorization(forChild: true)
                            childStore.recordScreenTimeAuthResult(approved: ok, mode: "child")
                        }
                    } label: {
                        Label("Authorize for Child (Family Sharing)", systemImage: "person.badge.shield.checkmark.fill")
                    }
                    .disabled(screenTime.isAuthorizing)

                    Button {
                        Task {
                            let ok = await screenTime.requestAuthorization(forChild: false)
                            childStore.recordScreenTimeAuthResult(approved: ok, mode: "individual")
                        }
                    } label: {
                        Label("Authorize on This Device (Individual)", systemImage: "iphone.badge.play")
                    }
                    .disabled(screenTime.isAuthorizing)

                    if let err = screenTime.lastError {
                        Text(err)
                            .font(.caption)
                            .foregroundColor(FamilyTheme.danger)
                    }
                }

                if let snap = childStore.snapshot, !snap.weeklyPolicies.isEmpty {
                    Section {
                        ForEach(snap.weeklyPolicies) { policy in
                            let summary = screenTime.tokenSummary(for: policy.id, snapshot: snap)
                            Button {
                                selectedPolicyForPicker = policy
                            } label: {
                                HStack {
                                    Circle()
                                        .fill(FamilyTheme.policyAccent(policy.color))
                                        .frame(width: 9, height: 9)
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(policy.name)
                                            .foregroundColor(FamilyTheme.ink)
                                        Text("\(summary.mode.displayTitle) · \(summary.appCount) apps, \(summary.categoryCount) categories")
                                            .font(.caption)
                                            .foregroundColor(FamilyTheme.muted)
                                    }
                                    Spacer()
                                    Image(systemName: "chevron.right")
                                        .font(.caption)
                                        .foregroundColor(FamilyTheme.muted)
                                }
                            }
                        }
                    } header: {
                        Text("Apps per Policy")
                    } footer: {
                        Text("iOS keeps app lists private on-device. Pick allowed or blocked apps for each weekly schedule policy here.")
                    }
                }

                Section("System Safeguards") {
                    Toggle("Prevent Deleting Apps", isOn: Binding(
                        get: { childStore.snapshot?.denyAppRemoval ?? true },
                        set: { childStore.updateSafeguards(denyAppRemoval: $0) }
                    ))
                    .tint(FamilyTheme.primary)

                    Toggle("Prevent Installing Apps", isOn: Binding(
                        get: { childStore.snapshot?.denyAppInstallation ?? false },
                        set: { childStore.updateSafeguards(denyAppInstallation: $0) }
                    ))
                    .tint(FamilyTheme.primary)

                    Toggle("Block In-App Purchases", isOn: Binding(
                        get: { childStore.snapshot?.denyInAppPurchases ?? false },
                        set: { childStore.updateSafeguards(denyInAppPurchases: $0) }
                    ))
                    .tint(FamilyTheme.primary)

                    Toggle("Filter Adult Websites", isOn: Binding(
                        get: { childStore.snapshot?.webAutoFilterEnabled ?? false },
                        set: { childStore.updateSafeguards(webAutoFilterEnabled: $0) }
                    ))
                    .tint(FamilyTheme.primary)
                }

                Section("Family Location") {
                    Button {
                        showLocationDisclosure = true
                    } label: {
                        HStack {
                            Text("Location Sharing")
                                .foregroundColor(FamilyTheme.ink)
                            Spacer()
                            StatusPill(locationManager.authorizationState, kind: locationManager.authorizationState == "background" ? "ok" : "warn")
                        }
                    }
                }

                Section("Parent Unlock PINs") {
                    let names = childStore.syncedParentPinNames
                    if names.isEmpty {
                        Text("No parent PINs synced yet. Each parent sets their own unlock PIN in the Parent App under Settings → Account & Sign-In.")
                            .font(.caption)
                            .foregroundColor(FamilyTheme.muted)
                    } else {
                        HStack(alignment: .top) {
                            VStack(alignment: .leading, spacing: 3) {
                                Text("Synced for \(names.count) \(names.count == 1 ? "parent" : "parents")")
                                    .font(.subheadline.weight(.semibold))
                                    .foregroundColor(FamilyTheme.ink)
                                Text(names.joined(separator: ", "))
                                    .font(.caption)
                                    .foregroundColor(FamilyTheme.muted)
                            }
                            Spacer()
                            StatusPill("Active", kind: "ok")
                        }
                        Text("Any parent's PIN can unlock this iPhone offline. Manage PINs in the Parent App under Settings → Account & Sign-In.")
                            .font(.caption2)
                            .foregroundColor(FamilyTheme.muted)
                    }
                }

                Section {
                    Button {
                        childStore.lockKidsModeNow()
                        dismiss()
                    } label: {
                        Label("Lock Kids Mode Now", systemImage: "lock.fill")
                            .fontWeight(.semibold)
                    }

                    Button(role: .destructive) {
                        confirmUnpair = true
                    } label: {
                        Label("Unpair This iPhone", systemImage: "link.badge.minus")
                    }
                }
            }
            .navigationTitle("Parent Controls")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("Done") { dismiss() }
                }
            }
            .sheet(isPresented: $showLocationDisclosure) {
                ChildLocationDisclosureView(locationManager: locationManager)
            }
            .sheet(item: $selectedPolicyForPicker) { policy in
                PolicyActivityPickerSheet(childStore: childStore, policy: policy)
            }
            .alert("Unpair This iPhone?", isPresented: $confirmUnpair) {
                Button("Cancel", role: .cancel) {}
                Button("Unpair", role: .destructive) {
                    dismiss()
                    childStore.unpairAndExitChildMode()
                }
            } message: {
                Text("This clears all Screen Time shields, stops location sharing, and returns this iPhone to setup.")
            }
        }
    }
}

private struct PolicyActivityPickerSheet: View {
    @ObservedObject var childStore: ChildModeStore
    let policy: SharedWeeklyPolicy
    @Environment(\.dismiss) private var dismiss

    @State private var mode: PolicySelectionMode = .blockSelected
    #if canImport(FamilyControls)
    @State private var selection = FamilyActivitySelection()
    #endif

    var body: some View {
        NavigationStack {
            VStack(spacing: 12) {
                Picker("Selection Mode", selection: $mode) {
                    ForEach(PolicySelectionMode.allCases, id: \.self) { m in
                        Text(m.displayTitle).tag(m)
                    }
                }
                .pickerStyle(.segmented)
                .padding(.horizontal, 16)
                .padding(.top, 12)

                #if canImport(FamilyControls)
                FamilyActivityPicker(selection: $selection)
                #else
                Spacer()
                Text("FamilyActivityPicker is unavailable on this platform.")
                    .foregroundColor(FamilyTheme.muted)
                Spacer()
                #endif
            }
            .background(FamilyTheme.background)
            .navigationTitle(policy.name)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Save") {
                        #if canImport(FamilyControls)
                        var snap = childStore.snapshot ?? ChildEnforcementSnapshot(
                            childName: childStore.childName,
                            deviceId: childStore.deviceId ?? "",
                            activePolicyId: policy.id,
                            activePolicyName: policy.name,
                            activePolicyColor: policy.color
                        )
                        childStore.screenTimeManager.saveSelection(selection, mode: mode, for: policy.id, snapshot: &snap)
                        childStore.updateSnapshot(snap)
                        #endif
                        dismiss()
                    }
                    .fontWeight(.semibold)
                }
            }
            .onAppear {
                #if canImport(FamilyControls)
                let current = childStore.screenTimeManager.selection(for: policy.id, snapshot: childStore.snapshot)
                selection = current.selection
                mode = current.mode
                #endif
            }
        }
    }
}
