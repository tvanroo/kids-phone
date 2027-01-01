import SwiftUI

public struct RequestsTabView: View {
    @ObservedObject var store: FamilyPhoneStore

    @State private var unlockTarget: PendingRequestItem?
    @State private var unlockPhrase: String = ""

    public init(store: FamilyPhoneStore) {
        self.store = store
    }

    private var state: HouseholdState? { store.state }

    private static let auditLabels: [String: String] = [
        "offline_unlock_success": "Parent Mode unlocked (Offline PIN)",
        "offline_unlock_failed": "Failed Parent PIN attempt",
        "online_unlock_approved": "Parent Mode approved remotely",
        "recovery_pin_updated": "Parent Unlock PIN updated",
        "kiosk_released": "Kiosk lock released",
        "kiosk_interrupted": "Kiosk lock interrupted",
        "device_owner_removed": "Device Owner protection removed",
        "network_restored": "Managed DNS settings restored",
        "subscription_released": "Kiosk auto-released (plan ended)",
        "parent_mode_ended": "Locked back into Kids Mode",
        "app_quarantined": "New Play Store download quarantined",
        "quarantine_approved": "Quarantined app approved",
        "quarantine_uninstall": "Quarantined app removed",
        "school_alert_dismissed": "School alert dismissed",
    ]

    private static let warnEvents: Set<String> = [
        "offline_unlock_failed",
        "kiosk_released",
        "kiosk_interrupted",
        "device_owner_removed",
    ]

    private static let okEvents: Set<String> = [
        "parent_mode_ended",
        "quarantine_approved",
    ]

    public var body: some View {
        NavigationStack {
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 18) {
                    if let state {
                        pendingSection(state)
                        auditLogSection(state)
                    } else {
                        ProgressView("Loading requests…")
                            .frame(maxWidth: .infinity)
                            .padding(.top, 60)
                    }
                }
                .padding(.horizontal, 16)
                .padding(.vertical, 14)
            }
            .background(FamilyTheme.background)
            .navigationTitle("Requests")
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button {
                        Task { await store.refresh() }
                    } label: {
                        Image(systemName: "arrow.clockwise")
                    }
                    .disabled(store.busy)
                }
            }
            .refreshable {
                await store.refresh()
            }
            .sheet(item: $unlockTarget) { target in
                UnlockConfirmSheet(
                    child: target.child,
                    minutes: target.minutes ?? 15,
                    phrase: $unlockPhrase,
                    busy: store.busy,
                    onCancel: {
                        unlockTarget = nil
                        unlockPhrase = ""
                    },
                    onConfirm: {
                        let phrase = unlockPhrase
                        unlockTarget = nil
                        unlockPhrase = ""
                        Task {
                            await store.decideRequest(target, approve: true, phrase: phrase)
                        }
                    }
                )
            }
        }
    }

    // MARK: - Pending Approvals

    @ViewBuilder
    private func pendingSection(_ state: HouseholdState) -> some View {
        let items = state.pendingRequests
        VStack(alignment: .leading, spacing: 10) {
            HStack {
                Text(items.isEmpty ? "Needs Your Approval" : "Needs Your Approval (\(items.count))")
                    .font(.subheadline.weight(.semibold))
                    .foregroundColor(FamilyTheme.muted)
                Spacer()
                if !state.canEdit {
                    StatusPill("View Only", kind: "muted")
                }
            }

            if items.isEmpty {
                VStack(spacing: 8) {
                    Image(systemName: "checkmark.circle.fill")
                        .font(.system(size: 32))
                        .foregroundColor(FamilyTheme.primary)
                    Text("All caught up")
                        .font(.headline)
                        .foregroundColor(FamilyTheme.ink)
                    Text("New Play Store downloads, extra-time requests, and Parent Mode requests appear here.")
                        .font(.subheadline)
                        .foregroundColor(FamilyTheme.muted)
                        .multilineTextAlignment(.center)
                }
                .frame(maxWidth: .infinity)
                .padding(.vertical, 28)
                .padding(.horizontal, 18)
                .background(FamilyTheme.surface)
                .overlay(
                    RoundedRectangle(cornerRadius: 16, style: .continuous)
                        .stroke(FamilyTheme.border, lineWidth: 1)
                )
                .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
            } else {
                ForEach(items) { item in
                    requestCard(item, state: state)
                }
            }
        }
    }

    private func requestCard(_ item: PendingRequestItem, state: HouseholdState) -> some View {
        let isAppKind = item.kind == "app" || item.kind == "install" || item.kind == "quarantine"
        let isQuarantine = item.kind == "quarantine"
        let pkg = item.pkg ?? ""
        let appLabel = (item.label?.isEmpty == false ? item.label : nil)
            ?? (!pkg.isEmpty ? (state.catalog[pkg] ?? pkg) : "App")
        let title = FamilyPhoneHelpers.formatRequestTitle(item, catalog: state.catalog)
        let subtitle = requestSubtitle(item, state: state)

        return VStack(alignment: .leading, spacing: 12) {
            HStack(alignment: .top, spacing: 12) {
                if isAppKind && !pkg.isEmpty {
                    AppIconView(
                        pkg: pkg,
                        label: appLabel,
                        digest: state.iconDigests[pkg] ?? "",
                        size: 42
                    )
                } else {
                    ZStack {
                        RoundedRectangle(cornerRadius: 10, style: .continuous)
                            .fill(FamilyTheme.primarySoft)
                        Image(systemName: iconSymbol(for: item.kind))
                            .font(.system(size: 18, weight: .semibold))
                            .foregroundColor(FamilyTheme.primary)
                    }
                    .frame(width: 42, height: 42)
                }

                VStack(alignment: .leading, spacing: 4) {
                    Text(title)
                        .font(.subheadline.weight(.semibold))
                        .foregroundColor(FamilyTheme.ink)
                        .fixedSize(horizontal: false, vertical: true)

                    Text(subtitle)
                        .font(.caption)
                        .foregroundColor(FamilyTheme.muted)
                        .fixedSize(horizontal: false, vertical: true)

                    if isQuarantine {
                        StatusPill("Quarantined", kind: "warn")
                            .padding(.top, 2)
                    }
                }
                Spacer(minLength: 0)
            }

            if state.canEdit {
                HStack(spacing: 10) {
                    Button {
                        if item.kind == "unlock" {
                            unlockPhrase = ""
                            unlockTarget = item
                        } else {
                            Task { await store.decideRequest(item, approve: true) }
                        }
                    } label: {
                        Text(isQuarantine ? "Approve App" : "Approve")
                            .font(.subheadline.weight(.semibold))
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 9)
                            .background(FamilyTheme.primaryFill)
                            .foregroundColor(.white)
                            .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                    }
                    .disabled(store.busy)

                    Button {
                        Task { await store.decideRequest(item, approve: false) }
                    } label: {
                        Text(isQuarantine ? "Uninstall" : "Decline")
                            .font(.subheadline.weight(.semibold))
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 9)
                            .background(isQuarantine ? FamilyTheme.dangerSoft : FamilyTheme.mutedBg)
                            .foregroundColor(isQuarantine ? FamilyTheme.danger : FamilyTheme.ink)
                            .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                    }
                    .disabled(store.busy)
                }
            }
        }
        .padding(14)
        .background(FamilyTheme.surface)
        .overlay(
            RoundedRectangle(cornerRadius: 16, style: .continuous)
                .stroke(isQuarantine ? FamilyTheme.alertBorder.opacity(0.6) : FamilyTheme.border, lineWidth: 1)
        )
        .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
    }

    private func iconSymbol(for kind: String) -> String {
        switch kind {
        case "unlock": return "lock.open.fill"
        case "time": return "clock.badge.plus"
        case "schedule": return "calendar.badge.clock"
        case "app", "install", "quarantine": return "app.badge.fill"
        default: return "tray.fill"
        }
    }

    private func requestSubtitle(_ item: PendingRequestItem, state: HouseholdState) -> String {
        var parts: [String] = [state.friendlyDeviceLabel(item.device, child: item.child)]
        if let mins = item.minutes, mins > 0 {
            parts.append("\(mins) min")
        }
        if item.kind == "quarantine" {
            parts.append("Blocked until approved")
        } else if item.kind == "unlock" {
            parts.append("Requires account password")
        } else if let scope = item.scope, !scope.isEmpty {
            parts.append(scope)
        }
        return parts.joined(separator: " · ")
    }

    // MARK: - Security & Unlock Log

    @ViewBuilder
    private func auditLogSection(_ state: HouseholdState) -> some View {
        let entries = Array(state.auditLog.prefix(30))
        VStack(alignment: .leading, spacing: 10) {
            Text("Security & Unlock Log")
                .font(.subheadline.weight(.semibold))
                .foregroundColor(FamilyTheme.muted)

            VStack(spacing: 0) {
                if entries.isEmpty {
                    Text("No Parent Mode unlocks or security events recorded yet.")
                        .font(.subheadline)
                        .foregroundColor(FamilyTheme.muted)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(14)
                } else {
                    ForEach(Array(entries.enumerated()), id: \.element.id) { index, entry in
                        auditRow(entry, state: state)
                        if index < entries.count - 1 {
                            Divider()
                                .padding(.leading, 32)
                        }
                    }
                }
            }
            .background(FamilyTheme.surface)
            .overlay(
                RoundedRectangle(cornerRadius: 16, style: .continuous)
                    .stroke(FamilyTheme.border, lineWidth: 1)
            )
            .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
        }
    }

    private func auditRow(_ entry: AuditLogEntry, state: HouseholdState) -> some View {
        let title = Self.auditLabels[entry.event]
            ?? entry.event.replacingOccurrences(of: "_", with: " ").capitalized
        let deviceLabel = state.friendlyDeviceLabel(entry.device, child: entry.child)
        let timestamp = formatTimestamp(entry.at, state: state)
        let dotColor = statusDotColor(for: entry.event)

        return HStack(alignment: .top, spacing: 10) {
            Circle()
                .fill(dotColor)
                .frame(width: 9, height: 9)
                .padding(.top, 5)

            VStack(alignment: .leading, spacing: 3) {
                Text(title)
                    .font(.subheadline.weight(.semibold))
                    .foregroundColor(FamilyTheme.ink)

                HStack(spacing: 4) {
                    Text(deviceLabel)
                    if !timestamp.isEmpty {
                        Text("·")
                        Text(timestamp)
                    }
                }
                .font(.caption)
                .foregroundColor(FamilyTheme.muted)

                if !entry.detail.isEmpty {
                    Text(entry.detail)
                        .font(.caption)
                        .foregroundColor(FamilyTheme.muted)
                } else if let lat = entry.lat, let lon = entry.lon {
                    Text(String(format: "%.3f, %.3f", lat, lon))
                        .font(.caption2)
                        .foregroundColor(FamilyTheme.muted)
                }
            }
            Spacer(minLength: 0)
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 12)
    }

    private func statusDotColor(for event: String) -> Color {
        if Self.warnEvents.contains(event) { return FamilyTheme.alertBorder }
        if Self.okEvents.contains(event) { return FamilyTheme.okFg }
        return FamilyTheme.primary
    }

    private func formatTimestamp(_ unixSeconds: Int64, state: HouseholdState) -> String {
        guard unixSeconds > 0 else { return "" }
        let df = DateFormatter()
        if !state.timezone.isEmpty, let tz = TimeZone(identifier: state.timezone) {
            df.timeZone = tz
        }
        df.dateStyle = .short
        df.timeStyle = .short
        return df.string(from: Date(timeIntervalSince1970: TimeInterval(unixSeconds)))
    }
}

// MARK: - Unlock Password Sheet

private struct UnlockConfirmSheet: View {
    let child: String
    let minutes: Int
    @Binding var phrase: String
    let busy: Bool
    let onCancel: () -> Void
    let onConfirm: () -> Void

    @FocusState private var fieldFocused: Bool

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    Text("Enter your account password to approve Parent Mode for \(child) (\(minutes) min).")
                        .font(.subheadline)
                        .foregroundColor(FamilyTheme.muted)
                }
                Section("Account Password") {
                    SecureField(text: $phrase, prompt: Text("Password").foregroundColor(FamilyTheme.muted)) {
                        EmptyView()
                    }
                    .foregroundColor(FamilyTheme.ink)
                        .textContentType(.password)
                        .autocorrectionDisabled()
                        .textInputAutocapitalization(.never)
                        .focused($fieldFocused)
                        .submitLabel(.done)
                        .onSubmit {
                            if !busy && phrase.count >= 8 {
                                onConfirm()
                            }
                        }
                }
            }
            .navigationTitle("Confirm Parent Mode")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel", action: onCancel)
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Approve", action: onConfirm)
                        .disabled(busy || phrase.count < 8)
                }
            }
            .onAppear {
                fieldFocused = true
            }
        }
        .tint(FamilyTheme.primary)
        .presentationDetents([.medium])
    }
}
