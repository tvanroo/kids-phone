import MapKit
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

    private struct EditableWindow: Identifiable {
        let id = UUID()
        var days: Set<Int>
        var startTime: Date
        var endTime: Date
    }

    @State private var policyId: String
    @State private var name: String
    @State private var color: String
    @State private var isDefault: Bool
    @State private var windows: [EditableWindow]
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
    @State private var showPinPicker: Bool = false
    @State private var showManualCoords: Bool = false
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
            let parsedWindows: [EditableWindow] = p.windows.map { win in
                EditableWindow(
                    days: Set(win.days),
                    startTime: Self.dateFromHHMM(win.start),
                    endTime: Self.dateFromHHMM(win.end)
                )
            }
            if parsedWindows.isEmpty {
                _windows = State(initialValue: [
                    EditableWindow(
                        days: Set([1, 2, 3, 4, 5]),
                        startTime: Self.dateFromHHMM("08:00"),
                        endTime: Self.dateFromHHMM("15:00")
                    )
                ])
            } else {
                _windows = State(initialValue: parsedWindows)
            }
        } else if presetSchool {
            _policyId = State(initialValue: "school")
            _name = State(initialValue: "School Hours")
            _color = State(initialValue: "blue")
            _isDefault = State(initialValue: false)
            _windows = State(initialValue: [
                EditableWindow(
                    days: Set([1, 2, 3, 4, 5]),
                    startTime: Self.dateFromHHMM("08:00"),
                    endTime: Self.dateFromHHMM("15:00")
                )
            ])
        } else {
            _policyId = State(initialValue: "pol-\(Int(Date().timeIntervalSince1970))")
            _name = State(initialValue: "")
            _color = State(initialValue: "amber")
            _isDefault = State(initialValue: false)
            _windows = State(initialValue: [
                EditableWindow(
                    days: Set([1, 2, 3, 4, 5]),
                    startTime: Self.dateFromHHMM("16:00"),
                    endTime: Self.dateFromHHMM("19:00")
                )
            ])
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
                            Text("Delete Schedule")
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
            .navigationTitle(editingPolicy == nil ? "Add Schedule" : "Edit Schedule")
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
                "Delete \(name.isEmpty ? "Schedule" : name)?",
                isPresented: $showDeleteConfirm,
                titleVisibility: .visible
            ) {
                Button("Delete Schedule", role: .destructive) {
                    deletePolicy()
                }
                Button("Cancel", role: .cancel) {}
            } message: {
                Text("This removes the schedule from \(childName)'s weekly calendar.")
            }
            .sheet(isPresented: $showPinPicker) {
                let fallbackInfo = initialPickerFallback
                SchoolPinPickerSheet(
                    initialCoordinate: parsedSchoolCoordinate,
                    fallbackCenter: fallbackInfo.center,
                    fallbackSpanDelta: fallbackInfo.spanDelta,
                    initialRadiusMeters: max(100, min(2000, Int(zoneRadiusText) ?? 250)),
                    initialLabel: zoneLabel
                ) { coord, radius, suggestedLabel in
                    zoneLatText = String(format: "%.6f", coord.latitude)
                    zoneLonText = String(format: "%.6f", coord.longitude)
                    zoneRadiusText = String(radius)
                    let curLabel = zoneLabel.trimmingCharacters(in: .whitespacesAndNewlines)
                    if let suggested = suggestedLabel, !suggested.isEmpty,
                       (curLabel.isEmpty || curLabel.lowercased() == "school") {
                        zoneLabel = String(suggested.prefix(64))
                    }
                    validationError = nil
                }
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
                Text("Schedule Name")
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

    private var isBedtimeLikePolicy: Bool {
        let lower = name.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        return !isDefault && (policyId == "bedtime" || lower.contains("bed") || lower.contains("sleep") || lower.contains("night"))
    }

    private var whenItAppliesCard: some View {
        let usedDays = windows.reduce(into: Set<Int>()) { $0.formUnion($1.days) }
        let remainingDays = Set(0...6).subtracting(usedDays)
        let addLabel = (windows.count == 1 && !remainingDays.isEmpty)
            ? "+ Add weekend / other days"
            : "+ Add time window"

        return VStack(alignment: .leading, spacing: 14) {
            HStack {
                Text("When It Applies")
                    .font(.headline)
                    .foregroundColor(FamilyTheme.ink)
                Spacer()
                if windows.count > 1 {
                    Text("\(windows.count) schedules")
                        .font(.caption)
                        .foregroundColor(FamilyTheme.muted)
                }
            }

            ForEach(Array(windows.enumerated()), id: \.element.id) { index, win in
                if index > 0 {
                    Divider()
                }
                VStack(alignment: .leading, spacing: 12) {
                    HStack {
                        Text(FamilyPhoneHelpers.formatDays(Array(win.days)))
                            .font(.caption.weight(.bold))
                            .foregroundColor(FamilyTheme.primary)
                        Spacer()
                        if windows.count > 1 {
                            Button(role: .destructive) {
                                withAnimation(.easeInOut(duration: 0.2)) {
                                    windows.removeAll { $0.id == win.id }
                                }
                            } label: {
                                Image(systemName: "trash")
                                    .font(.caption)
                                    .foregroundColor(FamilyTheme.danger)
                                    .padding(4)
                            }
                            .accessibilityLabel("Remove time window")
                        }
                    }

                    HStack(spacing: 8) {
                        ForEach(Array(dayChoices.enumerated()), id: \.offset) { _, item in
                            let active = win.days.contains(item.jsDay)
                            Button {
                                guard let idx = windows.firstIndex(where: { $0.id == win.id }) else { return }
                                if active {
                                    if windows[idx].days.count > 1 {
                                        windows[idx].days.remove(item.jsDay)
                                    }
                                } else {
                                    windows[idx].days.insert(item.jsDay)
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
                        DatePicker(
                            "Start",
                            selection: Binding(
                                get: { windows.first(where: { $0.id == win.id })?.startTime ?? win.startTime },
                                set: { newDate in
                                    if let idx = windows.firstIndex(where: { $0.id == win.id }) {
                                        windows[idx].startTime = newDate
                                    }
                                }
                            ),
                            displayedComponents: .hourAndMinute
                        )
                        .font(.subheadline.weight(.medium))
                        .foregroundColor(FamilyTheme.ink)

                        DatePicker(
                            "End",
                            selection: Binding(
                                get: { windows.first(where: { $0.id == win.id })?.endTime ?? win.endTime },
                                set: { newDate in
                                    if let idx = windows.firstIndex(where: { $0.id == win.id }) {
                                        windows[idx].endTime = newDate
                                    }
                                }
                            ),
                            displayedComponents: .hourAndMinute
                        )
                        .font(.subheadline.weight(.medium))
                        .foregroundColor(FamilyTheme.ink)
                    }
                }
            }

            if windows.count < 7 {
                Button {
                    let defaultDays = remainingDays.isEmpty ? Set([5, 6]) : remainingDays
                    let start: Date
                    let end: Date
                    if isBedtimeLikePolicy {
                        start = Self.dateFromHHMM("22:00")
                        end = Self.dateFromHHMM("08:00")
                    } else if let prev = windows.last {
                        start = prev.startTime
                        end = prev.endTime
                    } else {
                        start = Self.dateFromHHMM("16:00")
                        end = Self.dateFromHHMM("19:00")
                    }
                    withAnimation(.easeInOut(duration: 0.2)) {
                        windows.append(EditableWindow(days: defaultDays, startTime: start, endTime: end))
                    }
                } label: {
                    Text(addLabel)
                        .font(.caption.weight(.semibold))
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 9)
                        .background(FamilyTheme.primarySoft)
                        .foregroundColor(FamilyTheme.primary)
                        .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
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

    private var parsedSchoolCoordinate: CLLocationCoordinate2D? {
        guard let lat = Double(zoneLatText.trimmingCharacters(in: .whitespacesAndNewlines)),
              let lon = Double(zoneLonText.trimmingCharacters(in: .whitespacesAndNewlines)),
              lat.isFinite, lon.isFinite,
              (-90.0...90.0).contains(lat),
              (-180.0...180.0).contains(lon),
              !(lat == 0 && lon == 0)
        else { return nil }
        return CLLocationCoordinate2D(latitude: lat, longitude: lon)
    }

    private var initialPickerFallback: (center: CLLocationCoordinate2D, spanDelta: Double) {
        if let loc = store.state?.latestLocations[childName],
           loc.lat.isFinite, loc.lon.isFinite, !(loc.lat == 0 && loc.lon == 0) {
            return (CLLocationCoordinate2D(latitude: loc.lat, longitude: loc.lon), 0.03)
        }
        if let anyLoc = store.state?.latestLocations.values.first(where: { $0.lat.isFinite && $0.lon.isFinite && !($0.lat == 0 && $0.lon == 0) }) {
            return (CLLocationCoordinate2D(latitude: anyLoc.lat, longitude: anyLoc.lon), 0.05)
        }
        return (CLLocationCoordinate2D(latitude: 39.8283, longitude: -98.5795), 35.0)
    }

    private var schoolZoneCard: some View {
        let currentRadius = max(100, min(2000, Int(zoneRadiusText.trimmingCharacters(in: .whitespacesAndNewlines)) ?? 250))

        return VStack(alignment: .leading, spacing: 14) {
            Toggle(isOn: $zoneEnabled) {
                VStack(alignment: .leading, spacing: 2) {
                    Text("School Location & Alert")
                        .font(.headline)
                        .foregroundColor(FamilyTheme.ink)
                    Text("Alert parents if \(childName) leaves school during School Hours")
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

                if let pin = parsedSchoolCoordinate {
                    let previewSpan = max(0.004, Double(currentRadius) / 28_000.0)
                    let previewRegion = MKCoordinateRegion(
                        center: pin,
                        span: MKCoordinateSpan(latitudeDelta: previewSpan, longitudeDelta: previewSpan)
                    )
                    Button {
                        showPinPicker = true
                    } label: {
                        VStack(spacing: 0) {
                            Map(position: .constant(.region(previewRegion)), interactionModes: []) {
                                MapCircle(center: pin, radius: CLLocationDistance(currentRadius))
                                    .foregroundStyle(Color(hex: 0xF59E0B).opacity(0.22))
                                    .stroke(
                                        Color(hex: 0xD97706),
                                        style: StrokeStyle(lineWidth: 2, dash: [6, 5])
                                    )
                                Annotation(zoneLabel.isEmpty ? "School" : zoneLabel, coordinate: pin, anchor: .center) {
                                    Image(systemName: "building.columns.fill")
                                        .font(.system(size: 11, weight: .bold))
                                        .foregroundColor(.white)
                                        .frame(width: 24, height: 24)
                                        .background(Color(hex: 0xD97706))
                                        .clipShape(Circle())
                                        .overlay(Circle().stroke(Color.white, lineWidth: 1.5))
                                }
                            }
                            .frame(height: 145)
                            .allowsHitTesting(false)

                            HStack {
                                Image(systemName: "mappin.and.ellipse")
                                    .font(.caption.weight(.semibold))
                                    .foregroundColor(FamilyTheme.primary)
                                Text(String(format: "%.5f, %.5f · %dm radius", pin.latitude, pin.longitude, currentRadius))
                                    .font(.caption2.monospacedDigit())
                                    .foregroundColor(FamilyTheme.muted)
                                Spacer()
                                Text("Edit")
                                    .font(.caption.weight(.semibold))
                                    .foregroundColor(FamilyTheme.primary)
                            }
                            .padding(.horizontal, 12)
                            .padding(.vertical, 8)
                            .background(FamilyTheme.fieldBg)
                        }
                        .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                        .overlay(
                            RoundedRectangle(cornerRadius: 12, style: .continuous)
                                .stroke(FamilyTheme.border, lineWidth: 1)
                        )
                    }
                    .buttonStyle(.plain)
                }

                Button {
                    showPinPicker = true
                } label: {
                    HStack(spacing: 6) {
                        Image(systemName: "mappin.and.ellipse")
                            .font(.subheadline.weight(.semibold))
                        Text(parsedSchoolCoordinate == nil ? "Drop Pin on Map" : "Adjust Pin & Radius on Map")
                            .font(.subheadline.weight(.semibold))
                    }
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 10)
                    .background(FamilyTheme.primaryFill)
                    .foregroundColor(.white)
                    .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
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
                        .padding(.vertical, 8)
                        .background(FamilyTheme.primarySoft)
                        .foregroundColor(FamilyTheme.primary)
                        .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                    }
                }

                VStack(alignment: .leading, spacing: 8) {
                    Text("Distance from school (100–2000 m)")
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
                    Text("Wait before alerting (0–60 min)")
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

                DisclosureGroup("Enter coordinates manually", isExpanded: $showManualCoords) {
                    HStack(spacing: 10) {
                        coordField("Latitude", placeholder: "37.774900", text: $zoneLatText)
                        coordField("Longitude", placeholder: "-122.419400", text: $zoneLonText)
                    }
                    .padding(.top, 8)
                }
                .font(.caption.weight(.semibold))
                .foregroundColor(FamilyTheme.muted)
                .tint(FamilyTheme.primary)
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
            Text("Also update this schedule for")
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
            && (isDefault || (!windows.isEmpty && windows.allSatisfy { !$0.days.isEmpty }))
    }

    private func save() {
        validationError = nil
        let trimmedName = name.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmedName.isEmpty else {
            validationError = "Enter a schedule name."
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
                    validationError = "Distance from school must be between 100 and 2000 meters."
                    return
                }
                guard let grace = Int(zoneGraceText.trimmingCharacters(in: .whitespacesAndNewlines)),
                      (0...60).contains(grace)
                else {
                    validationError = "Wait before alerting must be between 0 and 60 minutes."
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
        let savedWindows: [WeeklyWindow] = isDefault
            ? []
            : windows.map { win in
                WeeklyWindow(
                    days: Array(win.days).sorted(),
                    start: Self.hhmmFromDate(win.startTime),
                    end: Self.hhmmFromDate(win.endTime)
                )
            }
        let newPolicy = WeeklyPolicy(
            id: policyId,
            name: trimmedName,
            color: color,
            isDefault: isDefault,
            apps: Array(selectedPkgs).sorted(),
            windows: savedWindows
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

// MARK: - Interactive School Pin-Drop & Geofence Picker Sheet

/// MapKit pin-drop picker with address/school search (`MKLocalSearch`), tap-anywhere pin drop (`MapReader`),
/// and live geofence circle sizing. Never uses `CLLocationManager` or `UserAnnotation()`.
private struct SchoolPinPickerSheet: View {
    let initialCoordinate: CLLocationCoordinate2D?
    let fallbackCenter: CLLocationCoordinate2D
    let fallbackSpanDelta: Double
    let initialRadiusMeters: Int
    let initialLabel: String
    let onConfirm: (CLLocationCoordinate2D, Int, String?) -> Void

    @Environment(\.dismiss) private var dismiss

    @State private var selectedCoordinate: CLLocationCoordinate2D?
    @State private var cameraPosition: MapCameraPosition
    @State private var cameraCenter: CLLocationCoordinate2D
    @State private var radiusMeters: Double
    @State private var searchQuery: String = ""
    @State private var isSearching: Bool = false
    @State private var searchError: String?
    @State private var matchedPlaceName: String?

    init(
        initialCoordinate: CLLocationCoordinate2D?,
        fallbackCenter: CLLocationCoordinate2D,
        fallbackSpanDelta: Double,
        initialRadiusMeters: Int,
        initialLabel: String,
        onConfirm: @escaping (CLLocationCoordinate2D, Int, String?) -> Void
    ) {
        self.initialCoordinate = initialCoordinate
        self.fallbackCenter = fallbackCenter
        self.fallbackSpanDelta = fallbackSpanDelta
        self.initialRadiusMeters = initialRadiusMeters
        self.initialLabel = initialLabel
        self.onConfirm = onConfirm

        let startCenter = initialCoordinate ?? fallbackCenter
        let startSpan = initialCoordinate.map { _ in
            max(0.005, Double(initialRadiusMeters) / 22_000.0)
        } ?? fallbackSpanDelta
        _selectedCoordinate = State(initialValue: initialCoordinate)
        _cameraCenter = State(initialValue: startCenter)
        _cameraPosition = State(
            initialValue: .region(
                MKCoordinateRegion(
                    center: startCenter,
                    span: MKCoordinateSpan(latitudeDelta: startSpan, longitudeDelta: startSpan)
                )
            )
        )
        _radiusMeters = State(initialValue: Double(max(100, min(2000, initialRadiusMeters))))
    }

    var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                searchBar

                ZStack {
                    MapReader { proxy in
                        Map(position: $cameraPosition) {
                            if let pin = selectedCoordinate {
                                MapCircle(center: pin, radius: CLLocationDistance(radiusMeters))
                                    .foregroundStyle(Color(hex: 0xF59E0B).opacity(0.22))
                                    .stroke(
                                        Color(hex: 0xD97706),
                                        style: StrokeStyle(lineWidth: 2.5, dash: [8, 6])
                                    )

                                Annotation(
                                    matchedPlaceName ?? (initialLabel.isEmpty ? "School" : initialLabel),
                                    coordinate: pin,
                                    anchor: .center
                                ) {
                                    Image(systemName: "building.columns.fill")
                                        .font(.system(size: 13, weight: .bold))
                                        .foregroundColor(.white)
                                        .frame(width: 30, height: 30)
                                        .background(Color(hex: 0xD97706))
                                        .clipShape(Circle())
                                        .overlay(Circle().stroke(Color.white, lineWidth: 2))
                                        .shadow(color: Color.black.opacity(0.28), radius: 4, y: 2)
                                }
                            }
                        }
                        .mapStyle(.standard(elevation: .flat))
                        .mapControls {
                            MapCompass()
                            MapScaleView()
                        }
                        .onMapCameraChange(frequency: .continuous) { ctx in
                            cameraCenter = ctx.region.center
                        }
                        .onTapGesture { screenPoint in
                            if let coord = proxy.convert(screenPoint, from: .local) {
                                withAnimation(.easeInOut(duration: 0.2)) {
                                    selectedCoordinate = coord
                                    matchedPlaceName = nil
                                }
                            }
                        }
                    }

                    // Subtle crosshair reticle when panning to drop at center
                    Image(systemName: "plus")
                        .font(.system(size: 18, weight: .medium))
                        .foregroundColor(FamilyTheme.primary.opacity(selectedCoordinate == nil ? 0.85 : 0.35))
                        .allowsHitTesting(false)

                    VStack {
                        if let err = searchError {
                            Text(err)
                                .font(.caption.weight(.medium))
                                .foregroundColor(FamilyTheme.danger)
                                .padding(.horizontal, 12)
                                .padding(.vertical, 6)
                                .background(FamilyTheme.dangerSoft.opacity(0.95))
                                .clipShape(Capsule())
                                .padding(.top, 10)
                        }
                        Spacer()
                        HStack {
                            Spacer()
                            Button {
                                withAnimation(.easeInOut(duration: 0.2)) {
                                    selectedCoordinate = cameraCenter
                                    matchedPlaceName = nil
                                }
                            } label: {
                                HStack(spacing: 5) {
                                    Image(systemName: "scope")
                                        .font(.caption.weight(.semibold))
                                    Text("Drop Pin at Center")
                                        .font(.caption.weight(.semibold))
                                }
                                .padding(.horizontal, 12)
                                .padding(.vertical, 8)
                                .background(FamilyTheme.surface.opacity(0.95))
                                .foregroundColor(FamilyTheme.primary)
                                .overlay(Capsule().stroke(FamilyTheme.border, lineWidth: 1))
                                .clipShape(Capsule())
                                .shadow(color: Color.black.opacity(0.16), radius: 4, y: 2)
                            }
                            .padding(12)
                        }
                    }
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)

                bottomControls
            }
            .background(FamilyTheme.background)
            .navigationTitle("Set School Location")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Use Location") {
                        guard let pin = selectedCoordinate else { return }
                        onConfirm(pin, Int(radiusMeters.rounded()), matchedPlaceName)
                        dismiss()
                    }
                    .fontWeight(.semibold)
                    .disabled(selectedCoordinate == nil)
                }
            }
        }
        .tint(FamilyTheme.primary)
    }

    private var searchBar: some View {
        HStack(spacing: 8) {
            HStack(spacing: 6) {
                Image(systemName: "magnifyingglass")
                    .font(.caption)
                    .foregroundColor(FamilyTheme.muted)
                TextField("Search school name or address", text: $searchQuery)
                    .font(.subheadline)
                    .foregroundColor(FamilyTheme.ink)
                    .textInputAutocapitalization(.words)
                    .autocorrectionDisabled()
                    .submitLabel(.search)
                    .onSubmit { runSearch() }
                if !searchQuery.isEmpty {
                    Button {
                        searchQuery = ""
                        searchError = nil
                    } label: {
                        Image(systemName: "xmark.circle.fill")
                            .font(.caption)
                            .foregroundColor(FamilyTheme.muted)
                    }
                }
            }
            .padding(.horizontal, 10)
            .padding(.vertical, 8)
            .background(FamilyTheme.fieldBg)
            .overlay(
                RoundedRectangle(cornerRadius: 10, style: .continuous)
                    .stroke(FamilyTheme.border, lineWidth: 1)
            )
            .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))

            Button(action: runSearch) {
                if isSearching {
                    ProgressView()
                        .controlSize(.small)
                        .frame(width: 44)
                } else {
                    Text("Search")
                        .font(.subheadline.weight(.semibold))
                }
            }
            .foregroundColor(FamilyTheme.primary)
            .disabled(searchQuery.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || isSearching)
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 10)
        .background(FamilyTheme.surface)
        .overlay(Divider(), alignment: .bottom)
    }

    private var bottomControls: some View {
        let intRadius = Int(radiusMeters.rounded())

        return VStack(alignment: .leading, spacing: 10) {
            if let pin = selectedCoordinate {
                Text(String(format: "Pin: %.5f, %.5f · %dm alert radius", pin.latitude, pin.longitude, intRadius))
                    .font(.caption.weight(.semibold).monospacedDigit())
                    .foregroundColor(FamilyTheme.ink)
            } else {
                Text("Tap anywhere on the map or search above to place the school pin.")
                    .font(.caption.weight(.medium))
                    .foregroundColor(FamilyTheme.muted)
            }

            HStack(spacing: 8) {
                Text("Radius")
                    .font(.caption.weight(.semibold))
                    .foregroundColor(FamilyTheme.muted)
                Slider(value: $radiusMeters, in: 100...2000, step: 50)
                    .tint(Color(hex: 0xD97706))
                Text("\(intRadius)m")
                    .font(.caption.weight(.bold).monospacedDigit())
                    .foregroundColor(FamilyTheme.ink)
                    .frame(width: 48, alignment: .trailing)
            }

            HStack(spacing: 8) {
                ForEach([150, 250, 500, 1000], id: \.self) { meters in
                    Button("\(meters)m") {
                        withAnimation(.easeInOut(duration: 0.2)) {
                            radiusMeters = Double(meters)
                        }
                    }
                    .font(.caption.weight(.semibold))
                    .padding(.horizontal, 12)
                    .padding(.vertical, 6)
                    .background(intRadius == meters ? FamilyTheme.primaryFill : FamilyTheme.mutedBg)
                    .foregroundColor(intRadius == meters ? .white : FamilyTheme.ink)
                    .clipShape(Capsule())
                }
                Spacer()
            }
        }
        .padding(16)
        .background(FamilyTheme.surface)
        .overlay(Divider(), alignment: .top)
    }

    private func runSearch() {
        let q = searchQuery.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !q.isEmpty, !isSearching else { return }
        isSearching = true
        searchError = nil
        let request = MKLocalSearch.Request()
        request.naturalLanguageQuery = q
        request.region = MKCoordinateRegion(
            center: selectedCoordinate ?? cameraCenter,
            span: MKCoordinateSpan(latitudeDelta: 0.35, longitudeDelta: 0.35)
        )
        Task {
            defer { isSearching = false }
            do {
                let response = try await MKLocalSearch(request: request).start()
                guard let item = response.mapItems.first else {
                    searchError = "No matching location found."
                    return
                }
                let coord = item.placemark.coordinate
                let spanDelta = max(0.006, (radiusMeters * 5.0) / 111_000.0)
                withAnimation(.easeInOut(duration: 0.35)) {
                    selectedCoordinate = coord
                    matchedPlaceName = item.name
                    cameraPosition = .region(
                        MKCoordinateRegion(
                            center: coord,
                            span: MKCoordinateSpan(latitudeDelta: spanDelta, longitudeDelta: spanDelta)
                        )
                    )
                }
            } catch {
                searchError = "Search failed. Try an address or drop a pin manually."
            }
        }
    }
}
