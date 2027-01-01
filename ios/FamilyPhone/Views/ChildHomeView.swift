import SwiftUI

public struct ChildHomeView: View {
    @ObservedObject var childStore: ChildModeStore
    @State private var showParentSheet: Bool = false
    @State private var isParentUnlocked: Bool = false

    public init(childStore: ChildModeStore) {
        self.childStore = childStore
    }

    public var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 16) {
                    if childStore.subscriptionEnded {
                        subscriptionEndedCard
                    }

                    if childStore.isInParentMode {
                        parentModeBanner
                    }

                    activePolicyCard

                    if let banner = childStore.banner, !banner.isEmpty {
                        HStack(alignment: .top, spacing: 10) {
                            Image(systemName: "info.circle.fill")
                                .foregroundColor(FamilyTheme.primary)
                            Text(banner)
                                .font(.footnote.weight(.medium))
                                .foregroundColor(FamilyTheme.ink)
                                .frame(maxWidth: .infinity, alignment: .leading)
                            Button {
                                childStore.banner = nil
                            } label: {
                                Image(systemName: "xmark")
                                    .font(.caption.weight(.bold))
                                    .foregroundColor(FamilyTheme.muted)
                            }
                        }
                        .padding(14)
                        .background(FamilyTheme.primarySoft)
                        .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
                    }

                    if let label = childStore.pendingRequestLabel {
                        HStack(spacing: 10) {
                            ProgressView()
                                .controlSize(.small)
                                .tint(FamilyTheme.primary)
                            Text(label)
                                .font(.subheadline.weight(.medium))
                                .foregroundColor(FamilyTheme.ink)
                            Spacer()
                        }
                        .padding(14)
                        .background(FamilyTheme.surface)
                        .overlay(
                            RoundedRectangle(cornerRadius: 16, style: .continuous)
                                .stroke(FamilyTheme.primary.opacity(0.35), lineWidth: 1)
                        )
                        .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
                    }

                    requestActionsCard

                    statusSummaryCard
                }
                .padding(.horizontal, 16)
                .padding(.vertical, 14)
            }
            .refreshable {
                await childStore.syncNow(silent: false)
            }
            .background(FamilyTheme.background.ignoresSafeArea())
            .navigationTitle(childStore.childName.isEmpty ? "Kids Mode" : "\(childStore.childName)'s iPhone")
            .navigationBarTitleDisplayMode(.large)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button {
                        isParentUnlocked = childStore.isInParentMode || !childStore.hasLocalPin
                        showParentSheet = true
                    } label: {
                        HStack(spacing: 5) {
                            Image(systemName: "lock.fill")
                                .font(.caption)
                            Text("Parent")
                                .font(.subheadline.weight(.semibold))
                        }
                    }
                    .tint(FamilyTheme.primary)
                }
            }
            .sheet(isPresented: $showParentSheet, onDismiss: {
                isParentUnlocked = false
            }) {
                if isParentUnlocked {
                    ChildParentControlsSheet(childStore: childStore)
                } else {
                    ChildParentUnlockSheet(childStore: childStore) {
                        isParentUnlocked = true
                    }
                }
            }
        }
    }

    private var subscriptionEndedCard: some View {
        VStack(alignment: .leading, spacing: 6) {
            Text("Household Plan Ended")
                .font(.headline)
                .foregroundColor(FamilyTheme.warnFg)
            Text("Screen Time restrictions have been automatically released. Ask your parent to renew in Family Phone.")
                .font(.subheadline)
                .foregroundColor(FamilyTheme.ink)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(16)
        .background(FamilyTheme.warnBg)
        .overlay(
            RoundedRectangle(cornerRadius: 18, style: .continuous)
                .stroke(FamilyTheme.alertBorder, lineWidth: 1)
        )
        .clipShape(RoundedRectangle(cornerRadius: 18, style: .continuous))
    }

    private var parentModeBanner: some View {
        let remMin = max(1, Int((childStore.parentModeRemainingSeconds + 59) / 60))
        return HStack(spacing: 12) {
            VStack(alignment: .leading, spacing: 2) {
                Text("Parent Mode Active")
                    .font(.subheadline.weight(.bold))
                    .foregroundColor(FamilyTheme.warnFg)
                Text("Shields paused · \(remMin)m remaining")
                    .font(.caption)
                    .foregroundColor(FamilyTheme.alertSubtitle)
            }
            Spacer()
            Button("Lock Now") {
                childStore.lockKidsModeNow()
            }
            .font(.caption.weight(.bold))
            .padding(.horizontal, 12)
            .padding(.vertical, 8)
            .background(FamilyTheme.primaryFill)
            .foregroundColor(.white)
            .clipShape(Capsule())
        }
        .padding(14)
        .background(FamilyTheme.warnBg)
        .overlay(
            RoundedRectangle(cornerRadius: 16, style: .continuous)
                .stroke(FamilyTheme.alertBorder.opacity(0.6), lineWidth: 1)
        )
        .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
    }

    private var activePolicyCard: some View {
        let pol = childStore.activePolicy
        let name = pol?.name ?? childStore.snapshot?.activePolicyName ?? "Everyday"
        let colorKey = pol?.color ?? childStore.snapshot?.activePolicyColor ?? "teal"
        let pillColors = FamilyTheme.policyPillColors(colorKey)

        return VStack(alignment: .leading, spacing: 14) {
            HStack {
                HStack(spacing: 8) {
                    Circle()
                        .fill(FamilyTheme.policyAccent(colorKey))
                        .frame(width: 10, height: 10)
                    Text(name)
                        .font(.title3.weight(.bold))
                        .foregroundColor(FamilyTheme.ink)
                }
                Spacer()
                Text(childStore.isInParentMode ? "Paused" : "Active")
                    .font(.caption.weight(.bold))
                    .padding(.horizontal, 10)
                    .padding(.vertical, 4)
                    .background(childStore.isInParentMode ? FamilyTheme.warnBg : pillColors.bg)
                    .foregroundColor(childStore.isInParentMode ? FamilyTheme.warnFg : pillColors.fg)
                    .clipShape(Capsule())
            }

            if let next = childStore.nextTransition {
                HStack(spacing: 6) {
                    Image(systemName: "clock")
                        .font(.caption)
                        .foregroundColor(FamilyTheme.muted)
                    Text("Next schedule change at \(next, style: .time)")
                        .font(.subheadline)
                        .foregroundColor(FamilyTheme.muted)
                }
            } else {
                Text("Synced with your family's weekly schedule.")
                    .font(.subheadline)
                    .foregroundColor(FamilyTheme.muted)
            }
        }
        .padding(18)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(FamilyTheme.surface)
        .overlay(
            RoundedRectangle(cornerRadius: 20, style: .continuous)
                .stroke(FamilyTheme.border, lineWidth: 1)
        )
        .clipShape(RoundedRectangle(cornerRadius: 20, style: .continuous))
    }

    private var requestActionsCard: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text("Need something?")
                .font(.headline)
                .foregroundColor(FamilyTheme.ink)

            HStack(spacing: 10) {
                Button {
                    Task { await childStore.requestExtraTime() }
                } label: {
                    VStack(spacing: 6) {
                        Image(systemName: "plus.circle.fill")
                            .font(.title3)
                        Text("Ask for +15 min")
                            .font(.caption.weight(.semibold))
                    }
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 14)
                    .background(FamilyTheme.primarySoft)
                    .foregroundColor(FamilyTheme.primary)
                    .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
                }
                .disabled(!childStore.timeRequestsEnabled || childStore.busy)

                Button {
                    Task { await childStore.requestParentUnlock() }
                } label: {
                    VStack(spacing: 6) {
                        Image(systemName: "lock.open.fill")
                            .font(.title3)
                        Text("Ask for Parent Mode")
                            .font(.caption.weight(.semibold))
                    }
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 14)
                    .background(FamilyTheme.fieldBg)
                    .foregroundColor(FamilyTheme.ink)
                    .overlay(
                        RoundedRectangle(cornerRadius: 14, style: .continuous)
                            .stroke(FamilyTheme.border, lineWidth: 1)
                    )
                    .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
                }
                .disabled(!childStore.unlockRequestsEnabled || childStore.busy)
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

    private var statusSummaryCard: some View {
        let stApproved = childStore.screenTimeManager.isAuthorized
        let locState = childStore.locationManager.authorizationState
        let locLabel: (String, String) = {
            switch locState {
            case "background": return ("Always On", "ok")
            case "foreground": return ("While Using", "warn")
            case "denied": return ("Off", "warn")
            default: return ("Not Set", "muted")
            }
        }()

        return VStack(alignment: .leading, spacing: 12) {
            Text("Protection Status")
                .font(.headline)
                .foregroundColor(FamilyTheme.ink)

            statusRow(
                icon: "hourglass",
                title: "iPhone Screen Time",
                pillText: stApproved ? "Authorized" : "Setup Needed",
                pillKind: stApproved ? "ok" : "warn"
            )
            Divider()
            statusRow(
                icon: "location.fill",
                title: "Family Location",
                pillText: locLabel.0,
                pillKind: locLabel.1
            )
            Divider()
            statusRow(
                icon: "arrow.triangle.2.circlepath",
                title: "Last Sync",
                pillText: childStore.lastSyncAt > 0 ? "Connected" : "Syncing…",
                pillKind: childStore.lastSyncAt > 0 ? "ok" : "muted"
            )
        }
        .padding(16)
        .background(FamilyTheme.surface)
        .overlay(
            RoundedRectangle(cornerRadius: 18, style: .continuous)
                .stroke(FamilyTheme.border, lineWidth: 1)
        )
        .clipShape(RoundedRectangle(cornerRadius: 18, style: .continuous))
    }

    private func statusRow(icon: String, title: String, pillText: String, pillKind: String) -> some View {
        HStack {
            Image(systemName: icon)
                .font(.subheadline)
                .foregroundColor(FamilyTheme.primary)
                .frame(width: 24)
            Text(title)
                .font(.subheadline)
                .foregroundColor(FamilyTheme.ink)
            Spacer()
            StatusPill(pillText, kind: pillKind)
        }
    }
}
