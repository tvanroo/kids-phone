import SwiftUI

public struct KidsTabView: View {
    @ObservedObject var store: FamilyPhoneStore
    @State private var showAddChild: Bool = false

    public init(store: FamilyPhoneStore) {
        self.store = store
    }

    public var body: some View {
        NavigationStack {
            Group {
                if let state = store.state {
                    ScrollView {
                        VStack(spacing: 14) {
                            topHeader(state: state)

                            if let banner = store.banner, !banner.isEmpty {
                                bannerView(banner)
                            }

                            ForEach(state.activeSchoolAlerts) { alert in
                                SchoolAlertBannerCard(
                                    alert: alert,
                                    busy: store.busy,
                                    canEdit: state.canEdit,
                                    onPrimary: { store.openLiveMap(for: alert.child) },
                                    onDismiss: { Task { await store.dismissSchoolAlert(alert.id) } }
                                )
                            }

                            if state.children.isEmpty {
                                emptyStateCard(canEdit: state.canEdit)
                            } else {
                                ForEach(Array(state.children.enumerated()), id: \.element.id) { index, child in
                                    NavigationLink {
                                        ChildDetailView(store: store, childName: child.name)
                                    } label: {
                                        childCard(state: state, child: child, index: index)
                                    }
                                    .buttonStyle(.plain)
                                }
                            }
                        }
                        .padding(.horizontal, 16)
                        .padding(.vertical, 12)
                    }
                    .refreshable {
                        await store.refresh(silent: false)
                    }
                    .sheet(isPresented: $showAddChild) {
                        AddChildSheet(store: store, state: state)
                    }
                } else {
                    VStack(spacing: 12) {
                        ProgressView()
                            .tint(FamilyTheme.primary)
                        Text("Loading family household…")
                            .font(.subheadline)
                            .foregroundColor(FamilyTheme.muted)
                    }
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                }
            }
            .background(FamilyTheme.background.ignoresSafeArea())
            .toolbar(.hidden, for: .navigationBar)
        }
    }

    private func topHeader(state: HouseholdState) -> some View {
        HStack(alignment: .center) {
            Text("Family Phone")
                .font(.largeTitle.weight(.bold))
                .foregroundColor(FamilyTheme.ink)
            Spacer()
            if state.canEdit {
                Button {
                    showAddChild = true
                } label: {
                    HStack(spacing: 4) {
                        Image(systemName: "plus")
                            .font(.footnote.weight(.bold))
                        Text("Add")
                            .font(.subheadline.weight(.semibold))
                    }
                    .padding(.horizontal, 14)
                    .padding(.vertical, 8)
                    .background(FamilyTheme.primary)
                    .foregroundColor(.white)
                    .clipShape(Capsule())
                }
                .disabled(store.busy)
            }
        }
        .padding(.top, 4)
    }

    private func bannerView(_ text: String) -> some View {
        HStack(spacing: 10) {
            Image(systemName: "info.circle.fill")
                .foregroundColor(FamilyTheme.primary)
            Text(text)
                .font(.footnote.weight(.medium))
                .foregroundColor(FamilyTheme.ink)
                .frame(maxWidth: .infinity, alignment: .leading)
            Button {
                store.banner = nil
            } label: {
                Image(systemName: "xmark")
                    .font(.caption.weight(.bold))
                    .foregroundColor(FamilyTheme.muted)
            }
            .accessibilityLabel("Dismiss message")
        }
        .padding(12)
        .background(FamilyTheme.primarySoft)
        .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
    }

    private func emptyStateCard(canEdit: Bool) -> some View {
        VStack(spacing: 14) {
            ZStack {
                Circle()
                    .fill(FamilyTheme.primarySoft)
                    .frame(width: 60, height: 60)
                Image(systemName: "figure.2.and.child.holdinghands")
                    .font(.system(size: 26, weight: .semibold))
                    .foregroundColor(FamilyTheme.primary)
            }
            Text("No kids added yet")
                .font(.headline)
                .foregroundColor(FamilyTheme.ink)
            Text("Add your first child to set schedules, allowed apps, and pair a phone.")
                .font(.subheadline)
                .foregroundColor(FamilyTheme.muted)
                .multilineTextAlignment(.center)
            if canEdit {
                Button {
                    showAddChild = true
                } label: {
                    Text("+ Add First Child")
                        .font(.subheadline.weight(.semibold))
                        .padding(.horizontal, 18)
                        .padding(.vertical, 10)
                        .background(FamilyTheme.primary)
                        .foregroundColor(.white)
                        .clipShape(Capsule())
                }
                .padding(.top, 4)
            }
        }
        .frame(maxWidth: .infinity)
        .padding(28)
        .background(FamilyTheme.surface)
        .overlay(
            RoundedRectangle(cornerRadius: 20, style: .continuous)
                .stroke(FamilyTheme.border, lineWidth: 1)
        )
        .clipShape(RoundedRectangle(cornerRadius: 20, style: .continuous))
    }

    private func childCard(state: HouseholdState, child: ChildProfile, index: Int) -> some View {
        let pill = state.childProtectionPill(for: child.name)
        let avatarColor = FamilyTheme.childPalette[index % FamilyTheme.childPalette.count]
        let initial = child.name.prefix(1).uppercased()
        let policies = state.weeklyPolicies[child.name] ?? []
        let defaultPolicy = policies.first(where: { $0.isDefault }) ?? policies.first
        let visibleApps = FamilyPhoneHelpers.resolveVisiblePolicyApps(
            installedMap: state.installedAppsMap(for: child.name),
            catalog: state.catalog,
            rawPkgs: defaultPolicy?.apps ?? []
        )
        let pendingCount = state.pendingRequests.filter { $0.child == child.name }.count
        let routineText = routineSummary(policies: policies, is24h: state.is24h)

        return VStack(alignment: .leading, spacing: 12) {
            HStack(spacing: 12) {
                ZStack {
                    Circle()
                        .fill(avatarColor)
                        .frame(width: 44, height: 44)
                    Text(initial.isEmpty ? "?" : initial)
                        .font(.headline.weight(.bold))
                        .foregroundColor(.white)
                }

                VStack(alignment: .leading, spacing: 3) {
                    Text("\(child.name) · \(child.profile)")
                        .font(.headline)
                        .foregroundColor(FamilyTheme.ink)
                        .lineLimit(1)
                    Text(routineText)
                        .font(.caption)
                        .foregroundColor(FamilyTheme.muted)
                        .lineLimit(1)
                }

                Spacer(minLength: 8)

                StatusPill(pill.text, kind: pill.kind)
            }

            HStack(spacing: 8) {
                if visibleApps.isEmpty {
                    Text("No allowed apps configured")
                        .font(.caption)
                        .foregroundColor(FamilyTheme.muted)
                } else {
                    HStack(spacing: 6) {
                        ForEach(Array(visibleApps.prefix(7)), id: \.pkg) { app in
                            AppIconView(
                                pkg: app.pkg,
                                label: app.label,
                                digest: state.iconDigests[app.pkg] ?? "",
                                size: 28
                            )
                        }
                        if visibleApps.count > 7 {
                            Text("+\(visibleApps.count - 7)")
                                .font(.caption2.weight(.bold))
                                .foregroundColor(FamilyTheme.muted)
                                .padding(.horizontal, 7)
                                .padding(.vertical, 6)
                                .background(FamilyTheme.mutedBg)
                                .clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))
                        }
                    }
                }

                Spacer()

                if pendingCount > 0 {
                    Text("\(pendingCount) pending")
                        .font(.caption2.weight(.bold))
                        .padding(.horizontal, 9)
                        .padding(.vertical, 4)
                        .background(FamilyTheme.warnBg)
                        .foregroundColor(FamilyTheme.warnFg)
                        .clipShape(Capsule())
                }

                Image(systemName: "chevron.right")
                    .font(.caption.weight(.semibold))
                    .foregroundColor(FamilyTheme.muted)
            }
        }
        .padding(16)
        .background(FamilyTheme.surface)
        .overlay(
            RoundedRectangle(cornerRadius: 18, style: .continuous)
                .stroke(FamilyTheme.border, lineWidth: 1)
        )
        .clipShape(RoundedRectangle(cornerRadius: 18, style: .continuous))
        .shadow(color: Color.black.opacity(0.03), radius: 6, x: 0, y: 2)
    }

    private func routineSummary(policies: [WeeklyPolicy], is24h: Bool) -> String {
        guard !policies.isEmpty else { return "No schedule yet" }
        let cal = Calendar.current
        let now = Date()
        let jsDay = cal.component(.weekday, from: now) - 1
        let hour = cal.component(.hour, from: now)
        let activeName = FamilyPhoneHelpers.activePolicyAt(policies: policies, day: jsDay, hour: hour)?.name ?? "Default"
        let bedtimePolicy = policies.first {
            let n = $0.name.lowercased()
            return !$0.isDefault && (n.contains("bed") || n.contains("sleep") || n.contains("night"))
        }
        if let bedWin = bedtimePolicy?.windows.first {
            let bedTime = FamilyPhoneHelpers.formatClock(bedWin.start, is24h: is24h)
            return "Now: \(activeName) · Bedtime \(bedTime)"
        }
        return "Now: \(activeName)"
    }
}

public struct AddChildSheet: View {
    @ObservedObject var store: FamilyPhoneStore
    let state: HouseholdState
    @Environment(\.dismiss) private var dismiss

    @State private var name: String = ""
    @State private var profile: String
    @State private var copyFrom: String = ""
    @State private var showContactDetails: Bool = false
    @State private var phone: String = ""
    @State private var email: String = ""
    @State private var address: String = ""

    public init(store: FamilyPhoneStore, state: HouseholdState) {
        self.store = store
        self.state = state
        _profile = State(initialValue: state.profiles.first ?? "Older Kids")
    }

    public var body: some View {
        NavigationStack {
            Form {
                Section("Child Details") {
                    TextField("First name", text: $name)
                        .textInputAutocapitalization(.words)
                    Picker("Age profile", selection: $profile) {
                        ForEach(state.profiles, id: \.self) { prof in
                            Text(prof).tag(prof)
                        }
                    }
                }

                if !state.children.isEmpty {
                    Section("Setup Shortcut") {
                        Picker("Copy settings from", selection: $copyFrom) {
                            Text("Start fresh").tag("")
                            ForEach(state.children) { existing in
                                Text(existing.name).tag(existing.name)
                            }
                        }
                    }
                }

                Section {
                    DisclosureGroup("Optional contact details", isExpanded: $showContactDetails) {
                        TextField("Phone number", text: $phone)
                            .keyboardType(.phonePad)
                        TextField("Email", text: $email)
                            .keyboardType(.emailAddress)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                        TextField("Address", text: $address)
                    }
                }
            }
            .navigationTitle("Add Child")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Add") {
                        let trimmed = name.trimmingCharacters(in: .whitespacesAndNewlines)
                        guard !trimmed.isEmpty else { return }
                        Task {
                            let ok = await store.addChild(
                                name: trimmed,
                                profile: profile,
                                copyFrom: copyFrom.isEmpty ? nil : copyFrom,
                                phone: phone.trimmingCharacters(in: .whitespacesAndNewlines),
                                email: email.trimmingCharacters(in: .whitespacesAndNewlines),
                                address: address.trimmingCharacters(in: .whitespacesAndNewlines)
                            )
                            if ok { dismiss() }
                        }
                    }
                    .fontWeight(.semibold)
                    .disabled(name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || store.busy)
                }
            }
        }
    }
}
