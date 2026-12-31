import SwiftUI

public struct PolicyEditorView: View {
    @ObservedObject var store: FamilyPhoneStore
    let childName: String
    let editingPolicy: WeeklyPolicy?
    let presetSchool: Bool
    @Environment(\.dismiss) private var dismiss

    private let colorOptions: [String] = ["teal", "amber", "blue", "purple", "slate"]
    private let dayChoices: [(label: String, jsDay: Int)] = [
        ("M", 1), ("T", 2), ("W", 3), ("T", 4), ("F", 5), ("S", 6), ("S", 0),
    ]

    @State private var policyId: String
    @State private var name: String
    @State private var color: String
    @State private var isDefault: Bool
    @State private var selectedDays: Set<Int>
    @State private var startTime: Date
    @State private var endTime: Date
    @State private var appItems: [AppTileItem] = []
    @State private var selectedPkgs: Set<String> = []
    @State private var appSearch: String = ""
    @State private var alsoApplyTo: Set<String> = []
    @State private var showDeleteConfirm: Bool = false

    // School location state
    @State private var zoneEnabled: Bool = false
    @State private var zoneLabel: String = "School"
    @State private var zoneLatText: String = ""
    @State private var zoneLonText: String = ""
    @State private var zoneRadiusText: String = "250"
    @State private var zoneGraceText: String = "10"
    @State private var validationError: String?

    @State private var loaded: Bool = false

    public init(
        store: FamilyPhoneStore,
        childName: String,
        editingPolicy: WeeklyPolicy?,
        presetSchool: Bool = false
    ) {
        self.store = store
        self.childName = childName
        self.editingPolicy = editingPolicy
        self.presetSchool = presetSchool

        if let p = editingPolicy {
            _policyId = State(initialValue: p.id)
            _name = State(initialValue: p.name)
            _color = State(initialValue: p.color)
            _isDefault = State(initialValue: p.isDefault)
            let win = p.windows.first
            _selectedDays = State(initialValue: Set(win?.days ?? [1, 2, 3, 4, 5]))
            _startTime = State(initialValue: Self.dateFromHHMM(win?.start ?? "08:00"))
            _endTime = State(initialValue: Self.dateFromHHMM(win?.end ?? "15:00"))
        } else if presetSchool {
            _policyId = State(initialValue: "school")
            _name = State(initialValue: "School Hours")
            _color = State(initialValue: "blue")
            _isDefault = State(initialValue: false)
            _selectedDays = State(initialValue: Set([1, 2, 3, 4, 5]))
            _startTime = State(initialValue: Self.dateFromHHMM("08:00"))
            _endTime = State(initialValue: Self.dateFromHHMM("15:00"))
        } else {
            _policyId = State(initialValue: "pol-\(Int(Date().timeIntervalSince1970))")
            _name = State(initialValue: "")
            _color = State(initialValue: "amber")
            _isDefault = State(initialValue: false)
            _selectedDays = State(initialValue: Set([1, 2, 3, 4, 5]))
            _startTime = State(initialValue: Self.dateFromHHMM("16:00"))
            _endTime = State(initialValue: Self.dateFromHHMM("19:00"))
        }
    }

    private var isSchoolPolicy: Bool {
        !isDefault && (policyId == "school" || name.lowercased().contains("school"))
    }

    public var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 16) {
                    if let validationError = validationError {
                        HStack(spacing: 8) {
                            Image(systemName: "exclamationmark.triangle.fill")
                                .foregroundColor(FamilyTheme.danger)
                            Text(validationError)
                                .font(.caption.weight(.medium))
                                .foregroundColor(FamilyTheme.danger)
                                .frame(maxWidth: .infinity, alignment: .leading)
                        }
                        .padding(12)
                        .background(FamilyTheme.dangerSoft)
                        .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                    }

                    policyBasicsCard

                    if !isDefault {
                        whenItAppliesCard
                    }

                    if isSchoolPolicy {
                        schoolZoneCard
                    }

                    allowedAppsCard

                    if let siblings = store.state?.childNames.filter({ $0 != childName }), !siblings.isEmpty {
                        applyToSiblingsCard(siblings: siblings)
                    }

                    if editingPolicy != nil && !isDefault {
                        Button(role: .destructive) {
                            showDeleteConfirm = true
                        } label: {
                            Text("Delete Policy")
                                .font(.subheadline.weight(.semibold))
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 13)
                                .background(FamilyTheme.surface)
                                .foregroundColor(FamilyTheme.danger)
                                .overlay(
                                    RoundedRectangle(cornerRadius: 14, style: .continuous)
                                        .stroke(FamilyTheme.danger.opacity(0.35), lineWidth: 1)
                                )
                                .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
                        }
                        .disabled(store.busy)
                    }
                }
                .padding(16)
            }
            .background(FamilyTheme.background.ignoresSafeArea())
            .navigationTitle(editingPolicy == nil ? "Add Policy" : "Edit Policy")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button {
                        save()
                    } label: {
                        Text("Save")
                            .font(.subheadline.weight(.semibold))
                            .padding(.horizontal, 14)
                            .padding(.vertical, 5)
                            .background(canSave ? FamilyTheme.primaryFill : FamilyTheme.primaryFill.opacity(0.4))
                            .foregroundColor(.white)
                            .clipShape(Capsule())
                    }
                    .disabled(!canSave || store.busy)
                }
            }
            .confirmationDialog(
                "Delete \(name.isEmpty ? "Policy" : name)?",
                isPresented: $showDeleteConfirm,
                titleVisibility: .visible
            ) {
                Button("Delete Policy", role: .destructive) {
                    deletePolicy()
                }
                Button("Cancel", role: .cancel) {}
            } message: {
                Text("This removes the policy from \(childName)'s weekly schedule.")
            }
            .onAppear {
                guard !loaded, let state = store.state else { return }
                loaded = true
                let built = FamilyPhoneHelpers.buildPolicyEditorItems(
                    installedMap: state.installedAppsMap(for: childName),
                    catalog: state.catalog,
                    existingApps: editingPolicy?.apps
                )
                appItems = built.items
                selectedPkgs = built.selected
                if let zone = state.schoolZones[childName] {
                    zoneEnabled = zone.enabled
                    zoneLabel = zone.label
                    if zone.lat != 0 || zone.lon != 0 {
                        zoneLatText = String(format: "%.6f", zone.lat)
                        zoneLonText = String(format: "%.6f", zone.lon)
                    }
                    zoneRadiusText = String(zone.radiusMeters)
                    zoneGraceText = String(zone.graceMinutes)
                }
            }
        }
    }

    private var policyBasicsCard: some View {
        VStack(alignment: .leading, spacing: 14) {
            VStack(alignment: .leading, spacing: 6) {
                Text("Policy Name")
                    .font(.caption.weight(.semibold))
                    .foregroundColor(FamilyTheme.muted)
                TextField("e.g. School Hours, Bedtime", text: $name)
                    .font(.body)
                    .foregroundColor(FamilyTheme.ink)
                    .padding(.horizontal, 12)
                    .padding(.vertical, 10)
                    .background(FamilyTheme.fieldBg)
                    .overlay(
                        RoundedRectangle(cornerRadius: 12, style: .continuous)
                            .stroke(FamilyTheme.border, lineWidth: 1)
                    )
                    .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
            }

            VStack(alignment: .leading, spacing: 8) {
                Text("Color")
                    .font(.caption.weight(.semibold))
                    .foregroundColor(FamilyTheme.muted)
                HStack(spacing: 14) {
                    ForEach(colorOptions, id: \.self) { option in
                        Button {
                            color = option
                        } label: {
                            ZStack {
                                Circle()
                                    .fill(FamilyTheme.policyAccent(option))
                                    .frame(width: 30, height: 30)
                                if color == option {
                                    Image(systemName: "checkmark")
                                        .font(.caption.weight(.bold))
                                        .foregroundColor(.white)
                                }
                            }
                            .overlay(
                                Circle()
                                    .stroke(color == option ? FamilyTheme.ink : Color.clear, lineWidth: 2)
                                    .padding(-3)
                            )
                        }
                        .accessibilityLabel(option.capitalized)
                    }
                    Spacer()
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

    private var whenItAppliesCard: some View {
        VStack(alignment: .leading, spacing: 14) {
            Text("When It Applies")
                .font(.headline)
                .foregroundColor(FamilyTheme.ink)

            HStack(spacing: 8) {
                ForEach(Array(dayChoices.enumerated()), id: \.offset) { _, item in
                    let active = selectedDays.contains(item.jsDay)
                    Button {
                        if active {
                            if selectedDays.count > 1 {
                                selectedDays.remove(item.jsDay)
                            }
                        } else {
                            selectedDays.insert(item.jsDay)
                        }
                    } label: {
                        Text(item.label)
                            .font(.caption.weight(.bold))
                            .frame(maxWidth: .infinity)
                            .frame(height: 36)
                            .background(active ? FamilyTheme.primaryFill : FamilyTheme.fieldBg)
                            .foregroundColor(active ? .white : FamilyTheme.muted)
                            .overlay(
                                Circle()
                                    .stroke(active ? Color.clear : FamilyTheme.border, lineWidth: 1)
                            )
                            .clipShape(Circle())
                    }
                }
            }

            HStack(spacing: 16) {
                DatePicker("Start", selection: $startTime, displayedComponents: .hourAndMinute)
                    .font(.subheadline.weight(.medium))
                    .foregroundColor(FamilyTheme.ink)
                DatePicker("End", selection: $endTime, displayedComponents: .hourAndMinute)
                    .font(.subheadline.weight(.medium))
                    .foregroundColor(FamilyTheme.ink)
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

    private var schoolZoneCard: some View {
        VStack(alignment: .leading, spacing: 14) {
            Toggle(isOn: $zoneEnabled) {
                VStack(alignment: .leading, spacing: 2) {
                    Text("School Location & Alert")
                        .font(.headline)
                        .foregroundColor(FamilyTheme.ink)
                    Text("Alert parents if \(childName) leaves school during this policy")
                        .font(.caption)
                        .foregroundColor(FamilyTheme.muted)
                }
            }
            .tint(FamilyTheme.primary)

            if zoneEnabled {
                VStack(alignment: .leading, spacing: 6) {
                    Text("School Name")
                        .font(.caption.weight(.semibold))
                        .foregroundColor(FamilyTheme.muted)
                    TextField("School", text: $zoneLabel)
                        .padding(.horizontal, 12)
                        .padding(.vertical, 9)
                        .background(FamilyTheme.fieldBg)
                        .overlay(
                            RoundedRectangle(cornerRadius: 10, style: .continuous)
                                .stroke(FamilyTheme.border, lineWidth: 1)
                        )
                        .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                }

                if let loc = store.state?.latestLocations[childName] {
                    Button {
                        zoneLatText = String(format: "%.6f", loc.lat)
                        zoneLonText = String(format: "%.6f", loc.lon)
                        validationError = nil
                    } label: {
                        HStack(spacing: 6) {
                            Image(systemName: "location.fill")
                                .font(.caption)
                            Text("Use \(childName)'s Current Location")
                                .font(.caption.weight(.semibold))
                        }
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 9)
                        .background(FamilyTheme.primarySoft)
                        .foregroundColor(FamilyTheme.primary)
                        .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                    }
                }

                HStack(spacing: 10) {
                    coordField("Latitude", placeholder: "37.774900", text: $zoneLatText)
                    coordField("Longitude", placeholder: "-122.419400", text: $zoneLonText)
                }

                VStack(alignment: .leading, spacing: 8) {
                    Text("Radius (100–2000 m)")
                        .font(.caption.weight(.semibold))
                        .foregroundColor(FamilyTheme.muted)
                    HStack(spacing: 8) {
                        TextField("250", text: $zoneRadiusText)
                            .keyboardType(.numberPad)
                            .padding(.horizontal, 10)
                            .padding(.vertical, 8)
                            .background(FamilyTheme.fieldBg)
                            .overlay(
                                RoundedRectangle(cornerRadius: 10, style: .continuous)
                                    .stroke(FamilyTheme.border, lineWidth: 1)
                            )
                            .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                            .frame(width: 90)

                        ForEach([150, 250, 500], id: \.self) { meters in
                            Button("\(meters)m") {
                                zoneRadiusText = String(meters)
                            }
                            .font(.caption.weight(.semibold))
                            .padding(.horizontal, 11)
                            .padding(.vertical, 7)
                            .background(zoneRadiusText == String(meters) ? FamilyTheme.primaryFill : FamilyTheme.mutedBg)
                            .foregroundColor(zoneRadiusText == String(meters) ? .white : FamilyTheme.ink)
                            .clipShape(Capsule())
                        }
                    }
                }

                VStack(alignment: .leading, spacing: 6) {
                    Text("Grace period (0–60 min)")
                        .font(.caption.weight(.semibold))
                        .foregroundColor(FamilyTheme.muted)
                    TextField("10", text: $zoneGraceText)
                        .keyboardType(.numberPad)
                        .padding(.horizontal, 10)
                        .padding(.vertical, 8)
                        .background(FamilyTheme.fieldBg)
                        .overlay(
                            RoundedRectangle(cornerRadius: 10, style: .continuous)
                                .stroke(FamilyTheme.border, lineWidth: 1)
                        )
                        .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                        .frame(width: 90)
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

    private func coordField(_ title: String, placeholder: String, text: Binding<String>) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(title)
                .font(.caption.weight(.semibold))
                .foregroundColor(FamilyTheme.muted)
            TextField(placeholder, text: text)
                .keyboardType(.numbersAndPunctuation)
                .font(.footnote.monospacedDigit())
                .padding(.horizontal, 10)
                .padding(.vertical, 8)
                .background(FamilyTheme.fieldBg)
                .overlay(
                    RoundedRectangle(cornerRadius: 10, style: .continuous)
                        .stroke(FamilyTheme.border, lineWidth: 1)
                )
                .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    private var allowedAppsCard: some View {
        let filteredItems: [AppTileItem] = {
            let q = appSearch.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
            guard !q.isEmpty else { return appItems }
            return appItems.filter { $0.label.lowercased().contains(q) || $0.pkg.lowercased().contains(q) }
        }()
        let selectedCount = appItems.filter { isItemSelected($0) }.count
        let digests = store.state?.iconDigests ?? [:]

        return VStack(alignment: .leading, spacing: 12) {
            HStack {
                Text("Allowed Apps")
                    .font(.headline)
                    .foregroundColor(FamilyTheme.ink)
                Spacer()
                StatusPill("\(selectedCount) allowed", kind: selectedCount > 0 ? "ok" : "muted")
            }

            if appItems.count > 6 {
                HStack(spacing: 8) {
                    Image(systemName: "magnifyingglass")
                        .font(.caption)
                        .foregroundColor(FamilyTheme.muted)
                    TextField("Search apps", text: $appSearch)
                        .font(.subheadline)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                }
                .padding(.horizontal, 10)
                .padding(.vertical, 8)
                .background(FamilyTheme.fieldBg)
                .overlay(
                    RoundedRectangle(cornerRadius: 10, style: .continuous)
                        .stroke(FamilyTheme.border, lineWidth: 1)
                )
                .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
            }

            let columns = [
                GridItem(.flexible(), spacing: 10),
                GridItem(.flexible(), spacing: 10),
                GridItem(.flexible(), spacing: 10),
            ]

            LazyVGrid(columns: columns, spacing: 10) {
                ForEach(filteredItems) { item in
                    let selected = isItemSelected(item)
                    Button {
                        toggleItem(item)
                    } label: {
                        VStack(spacing: 6) {
                            ZStack(alignment: .topTrailing) {
                                AppIconView(
                                    pkg: item.pkg,
                                    label: item.label,
                                    digest: digests[item.pkg] ?? "",
                                    size: 40
                                )
                                Image(systemName: selected ? "checkmark.circle.fill" : "circle")
                                    .font(.system(size: 16, weight: .bold))
                                    .foregroundColor(selected ? FamilyTheme.primary : FamilyTheme.muted.opacity(0.6))
                                    .background(FamilyTheme.surface.clipShape(Circle()))
                                    .offset(x: 6, y: -5)
                            }
                            Text(item.label)
                                .font(.caption2.weight(.medium))
                                .foregroundColor(FamilyTheme.ink)
                                .lineLimit(2)
                                .multilineTextAlignment(.center)
                        }
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 10)
                        .padding(.horizontal, 4)
                        .background(selected ? FamilyTheme.primarySoft : FamilyTheme.background)
                        .overlay(
                            RoundedRectangle(cornerRadius: 12, style: .continuous)
                                .stroke(selected ? FamilyTheme.primary : FamilyTheme.border, lineWidth: selected ? 1.5 : 1)
                        )
                        .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                    }
                    .buttonStyle(.plain)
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

    private func applyToSiblingsCard(siblings: [String]) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            Text("Also update this policy for")
                .font(.subheadline.weight(.semibold))
                .foregroundColor(FamilyTheme.ink)
            ForEach(siblings, id: \.self) { sibling in
                let checked = alsoApplyTo.contains(sibling)
                Button {
                    if checked {
                        alsoApplyTo.remove(sibling)
                    } else {
                        alsoApplyTo.insert(sibling)
                    }
                } label: {
                    HStack {
                        Text(sibling)
                            .font(.subheadline)
                            .foregroundColor(FamilyTheme.ink)
                        Spacer()
                        Image(systemName: checked ? "checkmark.square.fill" : "square")
                            .foregroundColor(checked ? FamilyTheme.primary : FamilyTheme.muted)
                    }
                    .padding(.vertical, 4)
                }
                .buttonStyle(.plain)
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

    private func isItemSelected(_ item: AppTileItem) -> Bool {
        item.pkgs.contains(where: { selectedPkgs.contains($0) })
    }

    private func toggleItem(_ item: AppTileItem) {
        if isItemSelected(item) {
            selectedPkgs.subtract(item.pkgs)
        } else {
            selectedPkgs.formUnion(item.pkgs)
        }
    }

    private var canSave: Bool {
        !name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            && (isDefault || !selectedDays.isEmpty)
    }

    private func save() {
        validationError = nil
        let trimmedName = name.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmedName.isEmpty else {
            validationError = "Enter a policy name."
            return
        }

        var schoolZoneToSave: SchoolZone?
        if isSchoolPolicy {
            if zoneEnabled {
                guard let lat = Double(zoneLatText.trimmingCharacters(in: .whitespacesAndNewlines)),
                      let lon = Double(zoneLonText.trimmingCharacters(in: .whitespacesAndNewlines)),
                      lat.isFinite, lon.isFinite,
                      (-90.0...90.0).contains(lat),
                      (-180.0...180.0).contains(lon)
                else {
                    validationError = "Enter valid finite latitude (-90 to 90) and longitude (-180 to 180)."
                    return
                }
                guard let radius = Int(zoneRadiusText.trimmingCharacters(in: .whitespacesAndNewlines)),
                      (100...2000).contains(radius)
                else {
                    validationError = "Radius must be between 100 and 2000 meters."
                    return
                }
                guard let grace = Int(zoneGraceText.trimmingCharacters(in: .whitespacesAndNewlines)),
                      (0...60).contains(grace)
                else {
                    validationError = "Grace period must be between 0 and 60 minutes."
                    return
                }
                let trimmedLabel = zoneLabel.trimmingCharacters(in: .whitespacesAndNewlines)
                schoolZoneToSave = SchoolZone(
                    enabled: true,
                    label: trimmedLabel.isEmpty ? "School" : trimmedLabel,
                    lat: lat,
                    lon: lon,
                    radiusMeters: radius,
                    graceMinutes: grace
                )
            } else if store.state?.schoolZones[childName] != nil {
                schoolZoneToSave = SchoolZone(
                    enabled: false,
                    label: zoneLabel.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? "School" : zoneLabel.trimmingCharacters(in: .whitespacesAndNewlines),
                    lat: Double(zoneLatText) ?? 0,
                    lon: Double(zoneLonText) ?? 0,
                    radiusMeters: max(100, min(2000, Int(zoneRadiusText) ?? 250)),
                    graceMinutes: max(0, min(60, Int(zoneGraceText) ?? 10))
                )
            }
        }

        var updatedPolicies = store.state?.weeklyPolicies[childName] ?? []
        let windows: [WeeklyWindow] = isDefault
            ? []
            : [WeeklyWindow(
                days: Array(selectedDays).sorted(),
                start: Self.hhmmFromDate(startTime),
                end: Self.hhmmFromDate(endTime)
            )]
        let newPolicy = WeeklyPolicy(
            id: policyId,
            name: trimmedName,
            color: color,
            isDefault: isDefault,
            apps: Array(selectedPkgs).sorted(),
            windows: windows
        )
        if let idx = updatedPolicies.firstIndex(where: { $0.id == policyId }) {
            updatedPolicies[idx] = newPolicy
        } else {
            updatedPolicies.append(newPolicy)
        }

        Task {
            let ok = await store.savePolicyAndZone(
                child: childName,
                policies: updatedPolicies,
                editedPolicyId: policyId,
                alsoApplyTo: Array(alsoApplyTo).sorted(),
                schoolZone: schoolZoneToSave
            )
            if ok { dismiss() }
        }
    }

    private func deletePolicy() {
        guard let editing = editingPolicy, !editing.isDefault else { return }
        let remaining = (store.state?.weeklyPolicies[childName] ?? []).filter { $0.id != editing.id }
        Task {
            let ok = await store.savePolicyAndZone(
                child: childName,
                policies: remaining,
                deletedPolicyName: editing.name,
                alsoApplyTo: Array(alsoApplyTo).sorted()
            )
            if ok { dismiss() }
        }
    }

    private static func dateFromHHMM(_ hhmm: String) -> Date {
        let parts = hhmm.split(separator: ":").compactMap { Int($0) }
        var comps = Calendar.current.dateComponents([.year, .month, .day], from: Date())
        comps.hour = parts.count >= 1 ? parts[0] : 8
        comps.minute = parts.count >= 2 ? parts[1] : 0
        return Calendar.current.date(from: comps) ?? Date()
    }

    private static func hhmmFromDate(_ date: Date) -> String {
        let comps = Calendar.current.dateComponents([.hour, .minute], from: date)
        return String(format: "%02d:%02d", comps.hour ?? 0, comps.minute ?? 0)
    }
}
