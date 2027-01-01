import SwiftUI

public struct ChildLocationDisclosureView: View {
    @ObservedObject var locationManager: ChildLocationManager
    @Environment(\.dismiss) private var dismiss

    public init(locationManager: ChildLocationManager) {
        self.locationManager = locationManager
    }

    public var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 18) {
                    VStack(alignment: .center, spacing: 10) {
                        ZStack {
                            Circle()
                                .fill(FamilyTheme.primarySoft)
                                .frame(width: 68, height: 68)
                            Image(systemName: "location.fill")
                                .font(.system(size: 30, weight: .semibold))
                                .foregroundColor(FamilyTheme.primary)
                        }
                        Text("Family Location Sharing")
                            .font(.title2.weight(.bold))
                            .foregroundColor(FamilyTheme.ink)
                        Text("Before enabling location on this child's iPhone, here is how Family Phone uses it:")
                            .font(.subheadline)
                            .foregroundColor(FamilyTheme.muted)
                            .multilineTextAlignment(.center)
                    }
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 8)

                    VStack(alignment: .leading, spacing: 14) {
                        disclosureRow(
                            icon: "map.fill",
                            title: "Live Family Map",
                            body: "Shows parents where this iPhone is on the private household map."
                        )
                        disclosureRow(
                            icon: "clock.arrow.circlepath",
                            title: "90-Day Route History",
                            body: "Saves offline-buffered location points so parents can review past trips. History auto-deletes after 90 days."
                        )
                        disclosureRow(
                            icon: "bell.badge.fill",
                            title: "School Hours Departure Alerts",
                            body: "Supports optional alerts when this iPhone is outside its configured school zone during School Hours, even when the app is closed."
                        )
                        disclosureRow(
                            icon: "hand.raised.fill",
                            title: "Private to Your Household",
                            body: "Zero ads and zero data brokers. Only signed-in parents in this family account can view location."
                        )
                    }
                    .padding(16)
                    .background(FamilyTheme.surface)
                    .overlay(
                        RoundedRectangle(cornerRadius: 18, style: .continuous)
                            .stroke(FamilyTheme.border, lineWidth: 1)
                    )
                    .clipShape(RoundedRectangle(cornerRadius: 18, style: .continuous))

                    VStack(spacing: 10) {
                        if locationManager.authorizationState == "notDetermined" {
                            Button {
                                locationManager.requestWhenInUse()
                            } label: {
                                Text("Continue & Enable Location")
                                    .font(.body.weight(.semibold))
                                    .frame(maxWidth: .infinity)
                                    .padding(.vertical, 13)
                                    .background(FamilyTheme.primaryFill)
                                    .foregroundColor(.white)
                                    .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
                            }
                        } else if locationManager.authorizationState == "foreground" {
                            Button {
                                locationManager.requestAlways()
                            } label: {
                                Text("Upgrade to Always Allow (Background)")
                                    .font(.body.weight(.semibold))
                                    .frame(maxWidth: .infinity)
                                    .padding(.vertical, 13)
                                    .background(FamilyTheme.primaryFill)
                                    .foregroundColor(.white)
                                    .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
                            }
                        } else if locationManager.authorizationState == "background" {
                            StatusPill("Always Allow Enabled", kind: "ok")
                                .frame(maxWidth: .infinity)
                        } else if locationManager.authorizationState == "denied" {
                            Text("Location is turned off in iOS Settings. Open Settings → Privacy & Security → Location Services → Family Phone to enable it.")
                                .font(.caption)
                                .foregroundColor(FamilyTheme.warnFg)
                                .padding(12)
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .background(FamilyTheme.warnBg)
                                .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                        }

                        Button("Done") {
                            dismiss()
                        }
                        .font(.subheadline.weight(.semibold))
                        .foregroundColor(FamilyTheme.muted)
                        .padding(.top, 4)
                    }
                }
                .padding(18)
            }
            .background(FamilyTheme.background.ignoresSafeArea())
            .navigationTitle("Location Disclosure")
            .navigationBarTitleDisplayMode(.inline)
        }
    }

    private func disclosureRow(icon: String, title: String, body: String) -> some View {
        HStack(alignment: .top, spacing: 12) {
            Image(systemName: icon)
                .font(.subheadline.weight(.semibold))
                .foregroundColor(FamilyTheme.primary)
                .frame(width: 24)
                .padding(.top, 2)
            VStack(alignment: .leading, spacing: 2) {
                Text(title)
                    .font(.subheadline.weight(.semibold))
                    .foregroundColor(FamilyTheme.ink)
                Text(body)
                    .font(.caption)
                    .foregroundColor(FamilyTheme.muted)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
    }
}
