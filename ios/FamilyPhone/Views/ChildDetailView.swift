import CoreImage.CIFilterBuiltins
import SwiftUI

public struct ChildDetailView: View {
    @ObservedObject var store: FamilyPhoneStore
    @Environment(\.dismiss) private var dismiss

    @State private var currentChildName: String
    @State private var showPhoneSheet: Bool = false
    @State private var showEditChildSheet: Bool = false
    @State private var showCopySheet: Bool = false
    @State private var showDnsSheet: Bool = false
    @State private var showAll24Hours: Bool = false
    @State private var activePolicySheet: PolicySheetTarget?

    private enum PolicySheetTarget: Identifiable {
        case new
        case edit(WeeklyPolicy)
        case newSchool

        var id: String {
            switch self {
            case .new: return "new"
            case .edit(let p): return "edit-\(p.id)"
            case .newSchool: return "new-school"
            }
        }
    }

    private let gridDays: [(label: String, jsDay: Int)] = [
        ("M", 1), ("T", 2), ("W", 3), ("T", 4), ("F", 5), ("S", 6), ("S", 0),
    ]

    public init(store: FamilyPhoneStore, childName: String) {
        self.store = store
        _currentChildName = State(initialValue: childName)
    }

    public var body: some View {
        Group {
            if let state = store.state, let child = state.children.first(where: { $0.name == currentChildName }) {
                let policies = state.weeklyPolicies[child.name] ?? []
                let siblings = state.children.map(\.name).filter { $0 != child.name }

                ScrollView {
                    VStack(spacing: 14) {
                        headerCard(state: state, child: child)

                        if !siblings.isEmpty && state.canEdit {
                            sharedSettingsRow(siblings: siblings)
                        }

                        policiesCard(state: state, child: child, policies: policies)

                        controlsCard(state: state, child: child, policies: policies)
                    }
                    .padding(.horizontal, 16)
                    .padding(.vertical, 12)
                }
                .refreshable {
                    await store.refresh(silent: false)
                }
                .sheet(isPresented: $showPhoneSheet) {
                    PhoneHealthSheet(store: store, childName: child.name)
                }
                .sheet(isPresented: $showEditChildSheet) {
                    EditChildSheet(
                        store: store,
                        state: state,
                        child: child,
                        onRenamed: { newName in currentChildName = newName },
                        onDeleted: { dismiss() }
                    )
                }
                .sheet(isPresented: $showCopySheet) {
                    CopySettingsSheet(store: store, sourceChild: child.name, siblings: siblings)
                }
                .sheet(isPresented: $showDnsSheet) {
                    DnsSafetySheet(store: store, child: child)
                }
                .sheet(item: $activePolicySheet) { target in
                    switch target {
                    case .new:
                        PolicyEditorView(
                            store: store,
                            childName: child.name,
                            editingPolicy: nil,
                            presetSchool: false
                        )
                    case .edit(let policy):
                        PolicyEditorView(
                            store: store,
                            childName: child.name,
                            editingPolicy: policy,
                            presetSchool: false
                        )
                    case .newSchool:
                        PolicyEditorView(
                            store: store,
                            childName: child.name,
                            editingPolicy: nil,
                            presetSchool: true
                        )
                    }
                }
            } else {
                VStack(spacing: 12) {
                    Text("Child not found")
                        .font(.headline)
                        .foregroundColor(FamilyTheme.ink)
                    Button("Back") { dismiss() }
                        .foregroundColor(FamilyTheme.primary)
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            }
        }
        .background(FamilyTheme.background.ignoresSafeArea())
        .navigationTitle(currentChildName)
        .navigationBarTitleDisplayMode(.inline)
    }

    private func headerCard(state: HouseholdState, child: ChildProfile) -> some View {
        let pill = state.childProtectionPill(for: child.name)
        let colorIndex = state.children.firstIndex(where: { $0.name == child.name }) ?? 0
        let avatarColor = FamilyTheme.childPalette[colorIndex % FamilyTheme.childPalette.count]

        return VStack(alignment: .leading, spacing: 14) {
            HStack(spacing: 12) {
                ZStack {
                    Circle()
                        .fill(avatarColor)
                        .frame(width: 48, height: 48)
                    Text(child.name.prefix(1).uppercased())
                        .font(.title3.weight(.bold))
                        .foregroundColor(.white)
                }
                VStack(alignment: .leading, spacing: 3) {
                    Text(child.name)
                        .font(.title3.weight(.bold))
                        .foregroundColor(FamilyTheme.ink)
                    Text(child.profile)
                        .font(.subheadline)
                        .foregroundColor(FamilyTheme.muted)
                }
                Spacer()
                StatusPill(pill.text, kind: pill.kind)
            }

            HStack(spacing: 10) {
                quickButton(title: "Phone", icon: "iphone", primary: false) {
                    showPhoneSheet = true
                }
                if state.canEdit {
                    quickButton(title: "Edit", icon: "pencil", primary: false) {
                        showEditChildSheet = true
                    }
                    quickButton(title: "+ Policy", icon: "plus", primary: true) {
                        activePolicySheet = .new
                    }
                }
            }
        }
        .padding(16)
        .background(FamilyTheme.surface)
        .overlay(
            RoundedRectangle(cornerRadius: 18, style: .continuous)
                .stroke(FamilyTheme.border, lineWidth: 1)
        )
        .clipShape(RoundedRectangle(cornerRadius: 18, style: .continuous))
    }

    private func quickButton(title: String, icon: String, primary: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 6) {
                if !title.hasPrefix("+") {
                    Image(systemName: icon)
                        .font(.caption.weight(.semibold))
                }
                Text(title)
                    .font(.subheadline.weight(.semibold))
            }
            .frame(maxWidth: .infinity)
            .padding(.vertical, 9)
            .background(primary ? FamilyTheme.primaryFill : FamilyTheme.fieldBg)
            .foregroundColor(primary ? .white : FamilyTheme.ink)
            .overlay(
                RoundedRectangle(cornerRadius: 12, style: .continuous)
                    .stroke(primary ? Color.clear : FamilyTheme.border, lineWidth: 1)
            )
            .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
        }
    }

    private func sharedSettingsRow(siblings: [String]) -> some View {
        HStack(spacing: 12) {
            Image(systemName: "square.on.square")
                .font(.subheadline.weight(.semibold))
                .foregroundColor(FamilyTheme.primary)
            VStack(alignment: .leading, spacing: 2) {
                Text("Shared Family Settings")
                    .font(.subheadline.weight(.semibold))
                    .foregroundColor(FamilyTheme.ink)
                Text("Reuse schedule, apps, or safety with \(siblings.count == 1 ? siblings[0] : "\(siblings.count) other kids")")
                    .font(.caption)
                    .foregroundColor(FamilyTheme.muted)
                    .lineLimit(1)
            }
            Spacer()
            Button("Copy to Kids…") {
                showCopySheet = true
            }
            .font(.caption.weight(.semibold))
            .padding(.horizontal, 11)
            .padding(.vertical, 7)
            .background(FamilyTheme.primarySoft)
            .foregroundColor(FamilyTheme.primary)
            .clipShape(Capsule())
        }
        .padding(14)
        .background(FamilyTheme.surface)
        .overlay(
            RoundedRectangle(cornerRadius: 16, style: .continuous)
                .stroke(FamilyTheme.border, lineWidth: 1)
        )
        .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
    }

    private func policiesCard(state: HouseholdState, child: ChildProfile, policies: [WeeklyPolicy]) -> some View {
        VStack(alignment: .leading, spacing: 14) {
            HStack(spacing: 8) {
                Text("Policies & Weekly Schedule")
                    .font(.headline)
                    .foregroundColor(FamilyTheme.ink)
                Spacer()
                if !policies.isEmpty {
                    Button {
                        withAnimation(.easeInOut(duration: 0.2)) {
                            showAll24Hours.toggle()
                        }
                    } label: {
                        Text(showAll24Hours ? "Compact" : "24h")
                            .font(.caption2.weight(.semibold))
                            .padding(.horizontal, 9)
                            .padding(.vertical, 4)
                            .background(showAll24Hours ? FamilyTheme.primaryFill : FamilyTheme.mutedBg)
                            .foregroundColor(showAll24Hours ? .white : FamilyTheme.ink)
                            .clipShape(Capsule())
                    }
                    .buttonStyle(.plain)
                }
                if state.canEdit {
                    Text("Tap to edit")
                        .font(.caption)
                        .foregroundColor(FamilyTheme.muted)
                }
            }

            if policies.isEmpty {
                Text("No policies configured yet.")
                    .font(.subheadline)
                    .foregroundColor(FamilyTheme.muted)
            } else {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        ForEach(policies) { pol in
                            let colors = FamilyTheme.policyPillColors(pol.color)
                            Button {
                                if state.canEdit {
                                    activePolicySheet = .edit(pol)
                                }
                            } label: {
                                HStack(spacing: 6) {
                                    Circle()
                                        .fill(FamilyTheme.policyAccent(pol.color))
                                        .frame(width: 8, height: 8)
                                    Text(pol.name)
                                        .font(.caption.weight(.semibold))
                                }
                                .padding(.horizontal, 11)
                                .padding(.vertical, 6)
                                .background(colors.bg)
                                .foregroundColor(colors.fg)
                                .clipShape(Capsule())
                            }
                            .disabled(!state.canEdit)
                        }
                    }
                }

                weeklyGrid(policies: policies, is24h: state.is24h, canEdit: state.canEdit)
            }
        }
        .padding(16)
        .background(FamilyTheme.surface)
        .overlay(
            RoundedRectangle(cornerRadius: 18, style: .continuous)
                .stroke(FamilyTheme.border, lineWidth: 1)
        )
        .clipShape(RoundedRectangle(cornerRadius: 18, style: .continuous))
    }

    private func weeklyGrid(policies: [WeeklyPolicy], is24h: Bool, canEdit: Bool) -> some View {
        let rows = FamilyPhoneHelpers.visibleScheduleRows(policies: policies, showAll24Hours: showAll24Hours)
        return VStack(spacing: 4) {
            HStack(spacing: 3) {
                Text("")
                    .frame(width: 30)
                ForEach(Array(gridDays.enumerated()), id: \.offset) { _, day in
                    Text(day.label)
                        .font(.caption2.weight(.bold))
                        .foregroundColor(FamilyTheme.muted)
                        .frame(maxWidth: .infinity)
                }
            }

            ForEach(rows) { row in
                HStack(spacing: 3) {
                    Text(shortHourLabel(row.hour, is24h: is24h))
                        .font(.system(size: 10, weight: .medium).monospacedDigit())
                        .foregroundColor(FamilyTheme.muted)
                        .frame(width: 30, alignment: .trailing)

                    ForEach(Array(gridDays.enumerated()), id: \.offset) { _, day in
                        let effectiveDay = (day.jsDay + row.dayOffset) % 7
                        let hit = FamilyPhoneHelpers.activePolicyAt(policies: policies, day: effectiveDay, hour: row.hour)
                        let fill = hit.map { FamilyTheme.policyBlock($0.color) } ?? FamilyTheme.mutedBg
                        Button {
                            if canEdit, let hit = hit {
                                activePolicySheet = .edit(hit)
                            }
                        } label: {
                            RoundedRectangle(cornerRadius: 4, style: .continuous)
                                .fill(fill)
                                .frame(height: 18)
                                .frame(maxWidth: .infinity)
                        }
                        .buttonStyle(.plain)
                        .disabled(!canEdit || hit == nil)
                        .accessibilityLabel("\(day.label) \(shortHourLabel(row.hour, is24h: is24h)): \(hit?.name ?? "None")")
                    }
                }
            }
        }
    }

    private func shortHourLabel(_ hour: Int, is24h: Bool) -> String {
        if is24h { return String(format: "%02d", hour) }
        let suffix = hour >= 12 ? "p" : "a"
        let h12 = hour % 12 == 0 ? 12 : hour % 12
        return "\(h12)\(suffix)"
    }

    private func controlsCard(state: HouseholdState, child: ChildProfile, policies: [WeeklyPolicy]) -> some View {
        let quarantineEnabled = child.playStoreMode != "blocked"
        let hasIosOnly = !state.phones(for: child.name).isEmpty && state.phones(for: child.name).allSatisfy { $0.platform == "ios" }
        let zone = state.schoolZones[child.name]
        let schoolPolicy = policies.first {
            !$0.isDefault && ($0.id == "school" || $0.name.lowercased().contains("school"))
        }

        return VStack(alignment: .leading, spacing: 14) {
            Text("Controls")
                .font(.headline)
                .foregroundColor(FamilyTheme.ink)

            Toggle(isOn: Binding(
                get: { quarantineEnabled },
                set: { newValue in
                    Task { await store.setPlayStoreMode(child: child.name, quarantine: newValue) }
                }
            )) {
                VStack(alignment: .leading, spacing: 2) {
                    Text("Google Play Store")
                        .font(.subheadline.weight(.semibold))
                        .foregroundColor(FamilyTheme.ink)
                    Text(hasIosOnly
                         ? "Applies to paired Android phones"
                         : (quarantineEnabled
                            ? "Auto-Quarantine · new downloads wait for approval"
                            : "Blocked in Kids Mode"))
                        .font(.caption)
                        .foregroundColor(FamilyTheme.muted)
                }
            }
            .tint(FamilyTheme.primary)
            .disabled(!state.canEdit || store.busy)

            Divider()

            Button {
                showDnsSheet = true
            } label: {
                HStack {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("Web & DNS Safety")
                            .font(.subheadline.weight(.semibold))
                            .foregroundColor(FamilyTheme.ink)
                        Text(dnsDescription(child.dns))
                            .font(.caption)
                            .foregroundColor(FamilyTheme.muted)
                    }
                    Spacer()
                    Image(systemName: "chevron.right")
                        .font(.caption.weight(.semibold))
                        .foregroundColor(FamilyTheme.muted)
                }
            }
            .buttonStyle(.plain)
            .disabled(!state.canEdit)

            Divider()

            Button {
                if let sp = schoolPolicy {
                    activePolicySheet = .edit(sp)
                } else {
                    activePolicySheet = .newSchool
                }
            } label: {
                HStack {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("School Location & Alert")
                            .font(.subheadline.weight(.semibold))
                            .foregroundColor(FamilyTheme.ink)
                        if let zone = zone, zone.enabled {
                            Text("\(zone.label) · \(zone.radiusMeters)m · \(zone.graceMinutes)m grace")
                                .font(.caption)
                                .foregroundColor(FamilyTheme.muted)
                        } else {
                            Text("Off · Alert if away during School Hours")
                                .font(.caption)
                                .foregroundColor(FamilyTheme.muted)
                        }
                    }
                    Spacer()
                    StatusPill(zone?.enabled == true ? "On" : "Off", kind: zone?.enabled == true ? "ok" : "muted")
                    Image(systemName: "chevron.right")
                        .font(.caption.weight(.semibold))
                        .foregroundColor(FamilyTheme.muted)
                }
            }
            .buttonStyle(.plain)
            .disabled(!state.canEdit)
        }
        .padding(16)
        .background(FamilyTheme.surface)
        .overlay(
            RoundedRectangle(cornerRadius: 18, style: .continuous)
                .stroke(FamilyTheme.border, lineWidth: 1)
        )
        .clipShape(RoundedRectangle(cornerRadius: 18, style: .continuous))
    }

    private func dnsDescription(_ dns: String) -> String {
        switch dns.lowercased() {
        case "family.cloudflare-dns.com":
            return "Cloudflare Families · malware & adult content"
        case "security.cloudflare-dns.com":
            return "Cloudflare Security · malware only"
        case "":
            return "Standard · default device DNS"
        default:
            return dns
        }
    }
}

// MARK: - Edit / Delete Child Sheet

private struct EditChildSheet: View {
    @ObservedObject var store: FamilyPhoneStore
    let state: HouseholdState
    let child: ChildProfile
    let onRenamed: (String) -> Void
    let onDeleted: () -> Void
    @Environment(\.dismiss) private var dismiss

    @State private var name: String
    @State private var profile: String
    @State private var phone: String
    @State private var email: String
    @State private var address: String
    @State private var confirmDelete: Bool = false

    init(
        store: FamilyPhoneStore,
        state: HouseholdState,
        child: ChildProfile,
        onRenamed: @escaping (String) -> Void,
        onDeleted: @escaping () -> Void
    ) {
        self.store = store
        self.state = state
        self.child = child
        self.onRenamed = onRenamed
        self.onDeleted = onDeleted
        _name = State(initialValue: child.name)
        _profile = State(initialValue: child.profile)
        _phone = State(initialValue: child.phoneNumber)
        _email = State(initialValue: child.email)
        _address = State(initialValue: child.address)
    }

    var body: some View {
        NavigationStack {
            Form {
                Section("Child Details") {
                    TextField("Name", text: $name)
                        .textInputAutocapitalization(.words)
                    Picker("Age profile", selection: $profile) {
                        ForEach(state.profiles, id: \.self) { prof in
                            Text(prof).tag(prof)
                        }
                    }
                }

                Section("Contact Details") {
                    TextField("Phone number", text: $phone)
                        .keyboardType(.phonePad)
                    TextField("Email", text: $email)
                        .keyboardType(.emailAddress)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                    TextField("Address", text: $address)
                }

                Section {
                    Button(role: .destructive) {
                        confirmDelete = true
                    } label: {
                        HStack {
                            Spacer()
                            Text("Remove \(child.name)")
                                .fontWeight(.semibold)
                            Spacer()
                        }
                    }
                }
            }
            .navigationTitle("Edit Child")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Save") {
                        let trimmed = name.trimmingCharacters(in: .whitespacesAndNewlines)
                        guard !trimmed.isEmpty else { return }
                        Task {
                            let ok = await store.editChild(
                                oldName: child.name,
                                newName: trimmed,
                                profile: profile,
                                phone: phone.trimmingCharacters(in: .whitespacesAndNewlines),
                                email: email.trimmingCharacters(in: .whitespacesAndNewlines),
                                address: address.trimmingCharacters(in: .whitespacesAndNewlines)
                            )
                            if ok {
                                onRenamed(trimmed)
                                dismiss()
                            }
                        }
                    }
                    .fontWeight(.semibold)
                    .disabled(name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || store.busy)
                }
            }
            .alert("Remove \(child.name)?", isPresented: $confirmDelete) {
                Button("Cancel", role: .cancel) {}
                Button("Remove", role: .destructive) {
                    Task {
                        let ok = await store.deleteChild(name: child.name)
                        if ok {
                            dismiss()
                            onDeleted()
                        }
                    }
                }
            } message: {
                Text("This removes \(child.name)'s profile and schedule from your household.")
            }
        }
    }
}

// MARK: - Copy Settings Sheet

private struct CopySettingsSheet: View {
    @ObservedObject var store: FamilyPhoneStore
    let sourceChild: String
    let siblings: [String]
    @Environment(\.dismiss) private var dismiss

    @State private var selectedTargets: Set<String>
    @State private var includeScheduleAndApps: Bool = true
    @State private var includeWebDnsSafety: Bool = true
    @State private var includePlayStore: Bool = true

    init(store: FamilyPhoneStore, sourceChild: String, siblings: [String]) {
        self.store = store
        self.sourceChild = sourceChild
        self.siblings = siblings
        _selectedTargets = State(initialValue: Set(siblings))
    }

    var body: some View {
        NavigationStack {
            Form {
                Section("Copy from \(sourceChild) to") {
                    ForEach(siblings, id: \.self) { sibling in
                        Button {
                            if selectedTargets.contains(sibling) {
                                selectedTargets.remove(sibling)
                            } else {
                                selectedTargets.insert(sibling)
                            }
                        } label: {
                            HStack {
                                Text(sibling)
                                    .foregroundColor(FamilyTheme.ink)
                                Spacer()
                                Image(systemName: selectedTargets.contains(sibling) ? "checkmark.circle.fill" : "circle")
                                    .foregroundColor(selectedTargets.contains(sibling) ? FamilyTheme.primary : FamilyTheme.muted)
                            }
                        }
                    }
                }

                Section {
                    Toggle("Weekly Schedule & Apps", isOn: $includeScheduleAndApps)
                        .tint(FamilyTheme.primary)
                    Toggle("Web & DNS Safety", isOn: $includeWebDnsSafety)
                        .tint(FamilyTheme.primary)
                    Toggle("Play Store Auto-Quarantine", isOn: $includePlayStore)
                        .tint(FamilyTheme.primary)
                } header: {
                    Text("What to copy")
                } footer: {
                    if includeWebDnsSafety != includePlayStore {
                        Text("Web & DNS Safety and Play Store Auto-Quarantine are synced together as household safety settings.")
                    }
                }
            }
            .navigationTitle("Copy Settings")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Copy") {
                        let incSafety = includeWebDnsSafety || includePlayStore
                        guard !selectedTargets.isEmpty && (includeScheduleAndApps || incSafety) else { return }
                        Task {
                            let ok = await store.copyChildSettings(
                                source: sourceChild,
                                targets: Array(selectedTargets).sorted(),
                                includePolicies: includeScheduleAndApps,
                                includeApps: includeScheduleAndApps,
                                includeSafety: incSafety
                            )
                            if ok { dismiss() }
                        }
                    }
                    .fontWeight(.semibold)
                    .disabled(selectedTargets.isEmpty || (!includeScheduleAndApps && !includeWebDnsSafety && !includePlayStore) || store.busy)
                }
            }
        }
    }
}

// MARK: - DNS Safety Sheet

private struct DnsSafetySheet: View {
    @ObservedObject var store: FamilyPhoneStore
    let child: ChildProfile
    @Environment(\.dismiss) private var dismiss

    private enum Preset: String, CaseIterable, Identifiable {
        case families = "Cloudflare Families"
        case security = "Cloudflare Security"
        case standard = "Standard"
        case custom = "Custom"

        var id: String { rawValue }
    }

    @State private var preset: Preset
    @State private var customDns: String
    @State private var vpnPackage: String

    init(store: FamilyPhoneStore, child: ChildProfile) {
        self.store = store
        self.child = child
        let lower = child.dns.lowercased()
        switch lower {
        case "family.cloudflare-dns.com":
            _preset = State(initialValue: .families)
            _customDns = State(initialValue: "")
        case "security.cloudflare-dns.com":
            _preset = State(initialValue: .security)
            _customDns = State(initialValue: "")
        case "":
            _preset = State(initialValue: .standard)
            _customDns = State(initialValue: "")
        default:
            _preset = State(initialValue: .custom)
            _customDns = State(initialValue: child.dns)
        }
        _vpnPackage = State(initialValue: child.vpn)
    }

    var body: some View {
        NavigationStack {
            Form {
                Section("DNS Protection") {
                    ForEach(Preset.allCases) { option in
                        Button {
                            preset = option
                        } label: {
                            HStack {
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(option.rawValue)
                                        .font(.subheadline.weight(.semibold))
                                        .foregroundColor(FamilyTheme.ink)
                                    Text(subtitle(for: option))
                                        .font(.caption)
                                        .foregroundColor(FamilyTheme.muted)
                                }
                                Spacer()
                                if preset == option {
                                    Image(systemName: "checkmark")
                                        .font(.subheadline.weight(.bold))
                                        .foregroundColor(FamilyTheme.primary)
                                }
                            }
                        }
                    }
                }

                if preset == .custom {
                    Section("Custom DNS Hostname") {
                        TextField("dns.example.com", text: $customDns)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                            .keyboardType(.URL)
                    }
                }

                if preset != .standard {
                    Section("Optional VPN App Package") {
                        TextField("e.g. com.example.vpn", text: $vpnPackage)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                    }
                }
            }
            .navigationTitle("Web & DNS Safety")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Save") {
                        Task {
                            let ok: Bool
                            switch preset {
                            case .standard:
                                ok = await store.setNetwork(child: child.name, inherit: true, dns: "", vpn: "")
                            case .families:
                                ok = await store.setNetwork(
                                    child: child.name,
                                    inherit: false,
                                    dns: "family.cloudflare-dns.com",
                                    vpn: vpnPackage.trimmingCharacters(in: .whitespacesAndNewlines)
                                )
                            case .security:
                                ok = await store.setNetwork(
                                    child: child.name,
                                    inherit: false,
                                    dns: "security.cloudflare-dns.com",
                                    vpn: vpnPackage.trimmingCharacters(in: .whitespacesAndNewlines)
                                )
                            case .custom:
                                ok = await store.setNetwork(
                                    child: child.name,
                                    inherit: false,
                                    dns: customDns.trimmingCharacters(in: .whitespacesAndNewlines),
                                    vpn: vpnPackage.trimmingCharacters(in: .whitespacesAndNewlines)
                                )
                            }
                            if ok { dismiss() }
                        }
                    }
                    .fontWeight(.semibold)
                    .disabled(store.busy || (preset == .custom && customDns.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty))
                }
            }
        }
    }

    private func subtitle(for preset: Preset) -> String {
        switch preset {
        case .families: return "Blocks malware and adult content"
        case .security: return "Blocks malware only"
        case .standard: return "Uses the device's default DNS"
        case .custom: return "Specify a Private DNS hostname"
        }
    }
}

// MARK: - Phone Health & Pairing Sheet

private struct PhoneHealthSheet: View {
    private struct CommandAck: Equatable {
        let phoneId: String
        let phoneLabel: String
        let command: String
        let minutes: Int?
        var confirmed: Bool
        var title: String
        var message: String
    }

    @ObservedObject var store: FamilyPhoneStore
    let childName: String
    @Environment(\.dismiss) private var dismiss

    @State private var confirmCodes: [String: String] = [:]
    @State private var phoneToUnpair: PhoneSummary?
    @State private var phoneToUnlock: PhoneSummary?
    @State private var phoneToSetPin: PhoneSummary?
    @State private var unlockPhrase: String = ""
    @State private var unlockMinutes: Int = 15
    @State private var unlockError: String?
    @State private var newPinValue: String = ""
    @State private var newPinConfirm: String = ""
    @State private var pinPhrase: String = ""
    @State private var pinError: String?
    @State private var commandAck: CommandAck?
    @State private var commandError: String?
    @State private var ackPollTask: Task<Void, Never>?

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 14) {
                    if let ack = commandAck {
                        commandAckCard(ack)
                    }
                    if let err = commandError {
                        commandErrorCard(err)
                    }
                    if let state = store.state {
                        let phones = state.phones(for: childName)

                        if state.canEdit {
                            Button {
                                Task { _ = await store.pairChild(childName) }
                            } label: {
                                HStack(spacing: 8) {
                                    Image(systemName: "qrcode")
                                        .font(.subheadline.weight(.semibold))
                                    Text("Pair Phone")
                                        .font(.subheadline.weight(.semibold))
                                }
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 12)
                                .background(FamilyTheme.primaryFill)
                                .foregroundColor(.white)
                                .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
                            }
                            .disabled(store.busy)
                        }

                        if let offer = store.pairingOffer, offer.child == childName {
                            pairingOfferCard(offer)
                        }

                        if phones.isEmpty {
                            VStack(spacing: 8) {
                                Image(systemName: "iphone.slash")
                                    .font(.title2)
                                    .foregroundColor(FamilyTheme.muted)
                                Text("No phones paired yet")
                                    .font(.headline)
                                    .foregroundColor(FamilyTheme.ink)
                                Text("Tap Pair Phone to display a QR code and link \(childName)'s iPhone or Android phone.")
                                    .font(.caption)
                                    .foregroundColor(FamilyTheme.muted)
                                    .multilineTextAlignment(.center)
                            }
                            .frame(maxWidth: .infinity)
                            .padding(24)
                            .background(FamilyTheme.surface)
                            .overlay(
                                RoundedRectangle(cornerRadius: 16, style: .continuous)
                                    .stroke(FamilyTheme.border, lineWidth: 1)
                            )
                            .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
                        } else {
                            ForEach(phones) { phone in
                                phoneCard(phone: phone, canEdit: state.canEdit)
                            }
                        }
                    }
                }
                .padding(16)
            }
            .background(FamilyTheme.background.ignoresSafeArea())
            .navigationTitle("\(childName)'s Phones")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("Done") { dismiss() }
                }
            }
            .alert("Unpair Phone?", isPresented: Binding(
                get: { phoneToUnpair != nil },
                set: { if !$0 { phoneToUnpair = nil } }
            )) {
                Button("Cancel", role: .cancel) { phoneToUnpair = nil }
                Button("Unpair", role: .destructive) {
                    if let target = phoneToUnpair {
                        Task { _ = await store.revokeDevice(target.id) }
                    }
                    phoneToUnpair = nil
                }
            } message: {
                Text("This phone will be disconnected from \(childName)'s household profile.")
            }
            .sheet(item: $phoneToUnlock) { target in
                unlockParentModeSheet(for: target)
            }
            .sheet(item: $phoneToSetPin) { target in
                setRecoveryPinSheet(for: target)
            }
            .onDisappear {
                ackPollTask?.cancel()
                ackPollTask = nil
            }
        }
        .tint(FamilyTheme.primary)
    }

    private func commandAckCard(_ ack: CommandAck) -> some View {
        let bg = ack.confirmed ? FamilyTheme.okBg : FamilyTheme.primarySoft
        let fg = ack.confirmed ? FamilyTheme.okFg : FamilyTheme.primary
        let border = ack.confirmed ? FamilyTheme.okFg.opacity(0.35) : FamilyTheme.primary.opacity(0.35)
        let icon = ack.confirmed ? "checkmark.circle.fill" : "checkmark.seal.fill"

        return HStack(alignment: .top, spacing: 10) {
            Image(systemName: icon)
                .font(.title3)
                .foregroundColor(fg)
                .padding(.top, 1)

            VStack(alignment: .leading, spacing: 4) {
                HStack(spacing: 6) {
                    Text(ack.title)
                        .font(.subheadline.weight(.bold))
                        .foregroundColor(fg)
                    if !ack.confirmed {
                        ProgressView()
                            .controlSize(.mini)
                            .tint(fg)
                    }
                }
                Text(ack.message)
                    .font(.caption)
                    .foregroundColor(FamilyTheme.ink)
                    .fixedSize(horizontal: false, vertical: true)
            }
            .frame(maxWidth: .infinity, alignment: .leading)

            Button {
                ackPollTask?.cancel()
                ackPollTask = nil
                commandAck = nil
            } label: {
                Image(systemName: "xmark")
                    .font(.caption.weight(.bold))
                    .foregroundColor(fg.opacity(0.8))
                    .padding(4)
            }
            .accessibilityLabel("Dismiss acknowledgement")
        }
        .padding(14)
        .background(bg)
        .overlay(
            RoundedRectangle(cornerRadius: 14, style: .continuous)
                .stroke(border, lineWidth: 1)
        )
        .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
    }

    private func commandErrorCard(_ text: String) -> some View {
        HStack(alignment: .top, spacing: 10) {
            Image(systemName: "exclamationmark.triangle.fill")
                .font(.subheadline)
                .foregroundColor(FamilyTheme.danger)
                .padding(.top, 1)
            Text(text)
                .font(.caption.weight(.medium))
                .foregroundColor(FamilyTheme.danger)
                .frame(maxWidth: .infinity, alignment: .leading)
            Button {
                commandError = nil
            } label: {
                Image(systemName: "xmark")
                    .font(.caption.weight(.bold))
                    .foregroundColor(FamilyTheme.danger.opacity(0.8))
                    .padding(4)
            }
            .accessibilityLabel("Dismiss error")
        }
        .padding(12)
        .background(FamilyTheme.dangerSoft)
        .overlay(
            RoundedRectangle(cornerRadius: 14, style: .continuous)
                .stroke(FamilyTheme.danger.opacity(0.35), lineWidth: 1)
        )
        .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
    }

    private func triggerHaptic(_ type: UINotificationFeedbackGenerator.FeedbackType) {
        let gen = UINotificationFeedbackGenerator()
        gen.prepare()
        gen.notificationOccurred(type)
    }

    private func startAckPolling(for phoneId: String, phoneLabel: String, command: String) {
        ackPollTask?.cancel()
        ackPollTask = Task {
            for _ in 0..<12 {
                try? await Task.sleep(nanoseconds: 5_000_000_000)
                guard !Task.isCancelled else { return }
                await store.refresh(silent: true)
                guard !Task.isCancelled else { return }
                guard let phone = store.state?.phones.first(where: { $0.id == phoneId }) else { continue }
                if command == "unlock_parent_mode" {
                    let statusLower = phone.status.lowercased()
                    let isUnlocked = phone.inParentMode || (!phone.pendingActions.contains("unlock_parent_mode") && statusLower.contains("parent"))
                    if isUnlocked {
                        commandAck = CommandAck(
                            phoneId: phoneId,
                            phoneLabel: phoneLabel,
                            command: command,
                            minutes: commandAck?.minutes,
                            confirmed: true,
                            title: "Parent Mode active on \(phoneLabel)",
                            message: "The phone has checked in and unlocked into Parent Mode."
                        )
                        triggerHaptic(.success)
                        return
                    }
                } else if command == "lock_kids_mode" {
                    if !phone.inParentMode && !phone.pendingActions.contains("lock_kids_mode") {
                        commandAck = CommandAck(
                            phoneId: phoneId,
                            phoneLabel: phoneLabel,
                            command: command,
                            minutes: nil,
                            confirmed: true,
                            title: "Kids Mode active on \(phoneLabel)",
                            message: "The phone has checked in and locked back into Kids Mode."
                        )
                        triggerHaptic(.success)
                        return
                    }
                }
            }
        }
    }

    private func pairingOfferCard(_ offer: PairingOffer) -> some View {
        VStack(spacing: 12) {
            Text("Scan on \(childName)'s iPhone or Android Phone")
                .font(.subheadline.weight(.bold))
                .foregroundColor(FamilyTheme.ink)

            if let qrImage = generateQRCode(from: offer.payload) {
                Image(uiImage: qrImage)
                    .interpolation(.none)
                    .resizable()
                    .scaledToFit()
                    .frame(width: 210, height: 210)
                    .padding(12)
                    .background(Color.white)
                    .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
                    .overlay(
                        RoundedRectangle(cornerRadius: 14, style: .continuous)
                            .stroke(FamilyTheme.border, lineWidth: 1)
                    )
            } else {
                Text("Unable to render QR code.")
                    .font(.caption)
                    .foregroundColor(FamilyTheme.danger)
            }

            if offer.expiresAt > 0 {
                let expiry = Date(timeIntervalSince1970: TimeInterval(offer.expiresAt))
                Text("Expires \(expiry, style: .time)")
                    .font(.caption)
                    .foregroundColor(FamilyTheme.muted)
            }

            Text("After scanning, enter the confirmation code shown on the phone below.")
                .font(.caption)
                .foregroundColor(FamilyTheme.muted)
                .multilineTextAlignment(.center)
        }
        .frame(maxWidth: .infinity)
        .padding(16)
        .background(FamilyTheme.surface)
        .overlay(
            RoundedRectangle(cornerRadius: 18, style: .continuous)
                .stroke(FamilyTheme.primary.opacity(0.4), lineWidth: 1.5)
        )
        .clipShape(RoundedRectangle(cornerRadius: 18, style: .continuous))
    }

    private func phoneCard(phone: PhoneSummary, canEdit: Bool) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack(alignment: .top) {
                VStack(alignment: .leading, spacing: 3) {
                    Text(phone.model.isEmpty ? (phone.platform == "ios" ? "iPhone" : "Android Phone") : phone.model)
                        .font(.headline)
                        .foregroundColor(FamilyTheme.ink)
                    Text(lastReportText(phone.last))
                        .font(.caption)
                        .foregroundColor(FamilyTheme.muted)
                }
                Spacer()
                StatusPill(
                    phone.confirmed ? (phone.status.isEmpty ? "Paired" : phone.status) : "Confirm Code",
                    kind: phone.confirmed && (phone.status.lowercased().contains("locked") || phone.status.lowercased().contains("screen time protected")) ? "ok" : "warn"
                )
            }

            HStack(spacing: 8) {
                if phone.platform == "ios" {
                    let stKind = phone.screenTimeAuth == "approved" ? "ok" : "warn"
                    StatusPill(phone.screenTimeAuth == "approved" ? "Screen Time" : "Screen Time Setup", kind: stKind)
                } else {
                    let netKind = phone.network == "matched" ? "ok" : (phone.network.isEmpty ? "muted" : "warn")
                    let netLabel = phone.network.isEmpty ? "Network: unknown" : "Network: \(phone.network)"
                    StatusPill(netLabel, kind: netKind)
                    if phone.isOwner {
                        StatusPill("Device Owner", kind: "info")
                    }
                }
                if !phone.locationAccess.isEmpty {
                    let locLabel: String = {
                        switch phone.locationAccess {
                        case "background": return "Location: Always"
                        case "foreground": return "Location: While Using"
                        case "denied": return "Location: Off"
                        default: return "Location: \(phone.locationAccess)"
                        }
                    }()
                    StatusPill(locLabel, kind: phone.locationAccess == "background" ? "ok" : "warn")
                }
            }

            if !phone.pendingActions.isEmpty {
                VStack(alignment: .leading, spacing: 4) {
                    Text("Pending Actions")
                        .font(.caption.weight(.semibold))
                        .foregroundColor(FamilyTheme.warnFg)
                    ForEach(phone.pendingActions, id: \.self) { action in
                        Text("• \(FamilyPhoneHelpers.formatPendingAction(action))")
                            .font(.caption)
                            .foregroundColor(FamilyTheme.warnFg)
                    }
                }
                .padding(10)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(FamilyTheme.warnBg)
                .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
            }

            if !phone.confirmed && canEdit {
                HStack(spacing: 8) {
                    TextField("Confirmation code", text: Binding(
                        get: { confirmCodes[phone.id] ?? "" },
                        set: { confirmCodes[phone.id] = $0 }
                    ))
                    .textInputAutocapitalization(.characters)
                    .autocorrectionDisabled()
                    .padding(.horizontal, 10)
                    .padding(.vertical, 8)
                    .background(FamilyTheme.fieldBg)
                    .overlay(
                        RoundedRectangle(cornerRadius: 10, style: .continuous)
                            .stroke(FamilyTheme.border, lineWidth: 1)
                    )
                    .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))

                    Button("Confirm") {
                        let code = (confirmCodes[phone.id] ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
                        guard !code.isEmpty else { return }
                        Task {
                            let ok = await store.confirmDevice(phone.id, code: code)
                            if ok { confirmCodes[phone.id] = nil }
                        }
                    }
                    .font(.subheadline.weight(.semibold))
                    .padding(.horizontal, 14)
                    .padding(.vertical, 8)
                    .background(FamilyTheme.primaryFill)
                    .foregroundColor(.white)
                    .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                    .disabled((confirmCodes[phone.id] ?? "").trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || store.busy)
                }
            }

            if phone.confirmed && canEdit {
                VStack(spacing: 8) {
                    HStack(spacing: 8) {
                        Button {
                            commandError = nil
                            let phoneLabel = phone.model.isEmpty ? "Android Phone" : phone.model
                            Task {
                                let ok = await store.sendDeviceCommand(
                                    child: childName,
                                    device: phone.id,
                                    command: "lock_kids_mode"
                                )
                                if ok {
                                    triggerHaptic(.success)
                                    commandAck = CommandAck(
                                        phoneId: phone.id,
                                        phoneLabel: phoneLabel,
                                        command: "lock_kids_mode",
                                        minutes: nil,
                                        confirmed: false,
                                        title: "Lock Kids Mode sent to \(phoneLabel)",
                                        message: "Waiting for phone to check in and lock into Kids Mode…"
                                    )
                                    startAckPolling(for: phone.id, phoneLabel: phoneLabel, command: "lock_kids_mode")
                                } else {
                                    triggerHaptic(.error)
                                    commandError = store.banner ?? "Could not lock phone. Please try again."
                                }
                            }
                        } label: {
                            Text("Lock Kids Mode")
                                .font(.caption.weight(.semibold))
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 9)
                                .background(FamilyTheme.primaryFill)
                                .foregroundColor(.white)
                                .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                        }
                        .disabled(store.busy)

                        Button {
                            unlockPhrase = ""
                            unlockMinutes = 15
                            unlockError = nil
                            commandError = nil
                            phoneToUnlock = phone
                        } label: {
                            Text("Unlock Parent Mode")
                                .font(.caption.weight(.semibold))
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 9)
                                .background(FamilyTheme.fieldBg)
                                .foregroundColor(FamilyTheme.ink)
                                .overlay(
                                    RoundedRectangle(cornerRadius: 10, style: .continuous)
                                        .stroke(FamilyTheme.border, lineWidth: 1)
                                )
                                .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                        }
                        .disabled(store.busy)
                    }

                    Button {
                        newPinValue = ""
                        newPinConfirm = ""
                        pinPhrase = ""
                        pinError = nil
                        commandError = nil
                        phoneToSetPin = phone
                    } label: {
                        HStack(spacing: 6) {
                            Image(systemName: "key.fill")
                                .font(.caption2)
                            Text("Set Unlock PIN")
                                .font(.caption.weight(.semibold))
                        }
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 8)
                        .background(FamilyTheme.fieldBg)
                        .foregroundColor(FamilyTheme.primary)
                        .overlay(
                            RoundedRectangle(cornerRadius: 10, style: .continuous)
                                .stroke(FamilyTheme.border, lineWidth: 1)
                        )
                        .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                    }
                    .disabled(store.busy)

                    Button(role: .destructive) {
                        phoneToUnpair = phone
                    } label: {
                        Text("Unpair Phone")
                            .font(.caption.weight(.semibold))
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 8)
                            .foregroundColor(FamilyTheme.danger)
                    }
                    .disabled(store.busy)
                }
            }
        }
        .padding(16)
        .background(FamilyTheme.surface)
        .overlay(
            RoundedRectangle(cornerRadius: 18, style: .continuous)
                .stroke(FamilyTheme.border, lineWidth: 1)
        )
        .clipShape(RoundedRectangle(cornerRadius: 18, style: .continuous))
    }

    private func unlockParentModeSheet(for phone: PhoneSummary) -> some View {
        let phoneLabel = phone.model.isEmpty ? (phone.platform == "ios" ? "iPhone" : "Android Phone") : phone.model
        let submitUnlock = {
            let pw = unlockPhrase
            let mins = unlockMinutes
            guard !pw.isEmpty, !store.busy else { return }
            unlockError = nil
            Task {
                let ok = await store.sendDeviceCommand(
                    child: childName,
                    device: phone.id,
                    command: "unlock_parent_mode",
                    extraFields: ["minutes": mins, "phrase": pw]
                )
                if ok {
                    triggerHaptic(.success)
                    commandAck = CommandAck(
                        phoneId: phone.id,
                        phoneLabel: phoneLabel,
                        command: "unlock_parent_mode",
                        minutes: mins,
                        confirmed: false,
                        title: "Parent Mode unlock sent (\(mins) min)",
                        message: "Queued for \(phoneLabel). It will unlock on its next check-in (usually within 30–60 sec)."
                    )
                    phoneToUnlock = nil
                    startAckPolling(for: phone.id, phoneLabel: phoneLabel, command: "unlock_parent_mode")
                } else {
                    triggerHaptic(.error)
                    unlockError = store.banner ?? "Could not unlock phone. Check your passphrase and try again."
                }
            }
        }

        return NavigationStack {
            Form {
                if let err = unlockError {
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

                Section("Duration") {
                    Stepper("\(unlockMinutes) minutes", value: $unlockMinutes, in: 1...120, step: 5)
                    HStack(spacing: 8) {
                        ForEach([15, 30, 60, 120], id: \.self) { mins in
                            Button("\(mins)m") {
                                unlockMinutes = mins
                            }
                            .font(.caption.weight(.semibold))
                            .padding(.horizontal, 12)
                            .padding(.vertical, 6)
                            .background(unlockMinutes == mins ? FamilyTheme.primaryFill : FamilyTheme.mutedBg)
                            .foregroundColor(unlockMinutes == mins ? .white : FamilyTheme.ink)
                            .clipShape(Capsule())
                            .buttonStyle(.plain)
                        }
                    }
                }
                .listRowBackground(FamilyTheme.surface)

                Section("Confirm with Parent Passphrase") {
                    SecureField("Enter parent passphrase", text: $unlockPhrase)
                        .textContentType(.password)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                        .submitLabel(.done)
                        .onSubmit { submitUnlock() }
                }
                .listRowBackground(FamilyTheme.surface)
            }
            .scrollContentBackground(.hidden)
            .background(FamilyTheme.background)
            .navigationTitle("Unlock Parent Mode")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { phoneToUnlock = nil }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(action: submitUnlock) {
                        if store.busy {
                            ProgressView()
                                .controlSize(.small)
                        } else {
                            Text("Unlock")
                                .fontWeight(.semibold)
                        }
                    }
                    .disabled(unlockPhrase.isEmpty || store.busy)
                }
            }
        }
        .tint(FamilyTheme.primary)
        .presentationDetents([.medium])
    }

    private func setRecoveryPinSheet(for phone: PhoneSummary) -> some View {
        let phoneLabel = phone.model.isEmpty ? (phone.platform == "ios" ? "iPhone" : "Android Phone") : phone.model
        let submitPin = {
            let trimmed = newPinValue.trimmingCharacters(in: .whitespacesAndNewlines)
            let confirm = newPinConfirm.trimmingCharacters(in: .whitespacesAndNewlines)
            guard (4...16).contains(trimmed.count), trimmed.allSatisfy(\.isNumber) else {
                pinError = "Enter a 4–16 digit PIN."
                return
            }
            guard trimmed == confirm else {
                pinError = "PINs do not match."
                return
            }
            guard !pinPhrase.isEmpty, !store.busy else { return }
            pinError = nil
            let pw = pinPhrase
            Task {
                let ok = await store.sendDeviceCommand(
                    child: childName,
                    device: phone.id,
                    command: "set_recovery_pin",
                    extraFields: ["value": trimmed, "isPassword": false, "phrase": pw]
                )
                if ok {
                    triggerHaptic(.success)
                    commandAck = CommandAck(
                        phoneId: phone.id,
                        phoneLabel: phoneLabel,
                        command: "set_recovery_pin",
                        minutes: nil,
                        confirmed: true,
                        title: "New Parent Unlock PIN sent to \(phoneLabel)",
                        message: "Applies on the phone's next check-in (usually within 15–30 sec)."
                    )
                    phoneToSetPin = nil
                } else {
                    triggerHaptic(.error)
                    pinError = store.banner ?? "Could not update Unlock PIN. Check your passphrase and try again."
                }
            }
        }

        return NavigationStack {
            Form {
                if let err = pinError {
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
                    SecureField("New 4–16 digit PIN", text: $newPinValue)
                        .keyboardType(.numberPad)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                    SecureField("Confirm PIN", text: $newPinConfirm)
                        .keyboardType(.numberPad)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                } header: {
                    Text("Parent Unlock PIN")
                } footer: {
                    Text("Sets the offline unlock PIN stored on \(phoneLabel).")
                }
                .listRowBackground(FamilyTheme.surface)

                Section("Confirm with Parent Passphrase") {
                    SecureField("Enter parent passphrase", text: $pinPhrase)
                        .textContentType(.password)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                        .submitLabel(.done)
                        .onSubmit { submitPin() }
                }
                .listRowBackground(FamilyTheme.surface)
            }
            .scrollContentBackground(.hidden)
            .background(FamilyTheme.background)
            .navigationTitle("Set Unlock PIN")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { phoneToSetPin = nil }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(action: submitPin) {
                        if store.busy {
                            ProgressView()
                                .controlSize(.small)
                        } else {
                            Text("Save")
                                .fontWeight(.semibold)
                        }
                    }
                    .disabled(newPinValue.count < 4 || newPinConfirm.count < 4 || pinPhrase.isEmpty || store.busy)
                }
            }
        }
        .tint(FamilyTheme.primary)
        .presentationDetents([.medium])
    }

    private func lastReportText(_ timestamp: Int64) -> String {
        guard timestamp > 0 else { return "Last report: never" }
        let date = Date(timeIntervalSince1970: TimeInterval(timestamp))
        let formatter = RelativeDateTimeFormatter()
        formatter.unitsStyle = .short
        return "Last report: \(formatter.localizedString(for: date, relativeTo: Date()))"
    }

    private func generateQRCode(from string: String) -> UIImage? {
        guard !string.isEmpty else { return nil }
        let context = CIContext()
        let filter = CIFilter.qrCodeGenerator()
        filter.message = Data(string.utf8)
        filter.correctionLevel = "M"
        guard let outputImage = filter.outputImage else { return nil }
        let scaled = outputImage.transformed(by: CGAffineTransform(scaleX: 8, y: 8))
        guard let cgImage = context.createCGImage(scaled, from: scaled.extent) else { return nil }
        return UIImage(cgImage: cgImage)
    }
}
