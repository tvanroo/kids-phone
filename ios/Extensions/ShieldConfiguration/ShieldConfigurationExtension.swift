import Foundation
import ManagedSettings
import ManagedSettingsUI
import UIKit

final class ShieldConfigurationExtension: ShieldConfigurationDataSource {
    private static let brandTeal = UIColor(red: 0x00 / 255.0, green: 0x45 / 255.0, blue: 0x41 / 255.0, alpha: 1.0)
    private static let brandLightBg = UIColor(red: 0xF4 / 255.0, green: 0xF7 / 255.0, blue: 0xF6 / 255.0, alpha: 0.96)
    private static let inkColor = UIColor(red: 0x14 / 255.0, green: 0x1D / 255.0, blue: 0x1C / 255.0, alpha: 1.0)
    private static let mutedColor = UIColor(red: 0x52 / 255.0, green: 0x61 / 255.0, blue: 0x5E / 255.0, alpha: 1.0)

    private func buildConfiguration(context: String) -> ShieldConfiguration {
        let snapshot = SharedChildStore.loadSnapshot()
        let policyName: String = {
            if let snap = snapshot, !snap.weeklyPolicies.isEmpty {
                let tz = TimeZone(identifier: snap.timeZoneId) ?? .current
                if let active = ChildPolicyScheduler.activePolicy(
                    policies: snap.weeklyPolicies,
                    at: Date(),
                    timeZone: tz
                ) {
                    return active.name
                }
            }
            return snapshot?.activePolicyName ?? "Kids Mode"
        }()

        let icon = UIImage(systemName: "shield.fill")?.withTintColor(Self.brandTeal, renderingMode: .alwaysOriginal)

        return ShieldConfiguration(
            backgroundBlurStyle: .systemMaterial,
            backgroundColor: Self.brandLightBg,
            icon: icon,
            title: ShieldConfiguration.Label(
                text: "Paused during \(policyName)",
                color: Self.inkColor
            ),
            subtitle: ShieldConfiguration.Label(
                text: "\(context) is paused right now by Family Phone.",
                color: Self.mutedColor
            ),
            primaryButtonLabel: ShieldConfiguration.Label(
                text: "OK",
                color: .white
            ),
            primaryButtonBackgroundColor: Self.brandTeal,
            secondaryButtonLabel: ShieldConfiguration.Label(
                text: "Ask Parent for +15 min",
                color: Self.brandTeal
            )
        )
    }

    override func configuration(shielding application: Application) -> ShieldConfiguration {
        buildConfiguration(context: application.localizedDisplayName ?? "This app")
    }

    override func configuration(shielding application: Application, in category: ActivityCategory) -> ShieldConfiguration {
        buildConfiguration(context: application.localizedDisplayName ?? category.localizedDisplayName ?? "This app")
    }

    override func configuration(shielding webDomain: WebDomain) -> ShieldConfiguration {
        buildConfiguration(context: webDomain.domain ?? "This website")
    }

    override func configuration(shielding webDomain: WebDomain, in category: ActivityCategory) -> ShieldConfiguration {
        buildConfiguration(context: webDomain.domain ?? category.localizedDisplayName ?? "This website")
    }
}
