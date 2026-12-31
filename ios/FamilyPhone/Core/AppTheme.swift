import SwiftUI
import UIKit

public enum FamilyTheme {
    public static let primary = Color.adaptive(light: 0x004541, dark: 0x2DD4BF)
    public static let primaryFill = Color.adaptive(light: 0x004541, dark: 0x0F766E)
    public static let primarySoft = Color.adaptive(light: 0xE0F2F0, dark: 0x132E2B)
    public static let background = Color.adaptive(light: 0xF4F7F6, dark: 0x0C1110)
    public static let surface = Color.adaptive(light: 0xFFFFFF, dark: 0x171E1D)
    public static let fieldBg = Color.adaptive(light: 0xF4F7F6, dark: 0x222B29)
    public static let ink = Color.adaptive(light: 0x141D1C, dark: 0xF1F5F4)
    public static let muted = Color.adaptive(light: 0x52615E, dark: 0x9CAFA9)
    public static let border = Color.adaptive(light: 0xD5E0DD, dark: 0x2A3634)

    public static let okBg = Color.adaptive(light: 0xDCFCE7, dark: 0x123524)
    public static let okFg = Color.adaptive(light: 0x14532D, dark: 0x86EFAC)
    public static let warnBg = Color.adaptive(light: 0xFEF3C7, dark: 0x3A270B)
    public static let warnFg = Color.adaptive(light: 0x78350F, dark: 0xFCD34D)
    public static let infoBg = Color.adaptive(light: 0xDBEAFE, dark: 0x162B4D)
    public static let infoFg = Color.adaptive(light: 0x1E3A8A, dark: 0x93C5FD)
    public static let alertBg = Color.adaptive(light: 0xFFFBEB, dark: 0x2D1E08)
    public static let alertBorder = Color.adaptive(light: 0xD97706, dark: 0xF59E0B)
    public static let alertAction = Color.adaptive(light: 0xB45309, dark: 0xD97706)
    public static let alertSubtitle = Color.adaptive(light: 0x92400E, dark: 0xFDE68A)
    public static let mutedBg = Color.adaptive(light: 0xE3ECE9, dark: 0x25302E)
    public static let danger = Color.adaptive(light: 0xB91C1C, dark: 0xF87171)
    public static let dangerSoft = Color.adaptive(light: 0xFEE2E2, dark: 0x3B1518)
    public static let bannerBg = Color.adaptive(light: 0x141D1C, dark: 0x263331)
    public static let bannerFg = Color.adaptive(light: 0xFFFFFF, dark: 0xF1F5F4)

    public static let childPalette: [Color] = [
        Color(hex: 0x0F766E),
        Color(hex: 0xC2410C),
        Color(hex: 0x1D4ED8),
        Color(hex: 0x7E22CE),
        Color(hex: 0xBE123C),
        Color(hex: 0x15803D),
    ]

    public static func policyAccent(_ name: String) -> Color {
        switch name {
        case "amber": return Color.adaptive(light: 0xD97706, dark: 0xF59E0B)
        case "blue": return Color.adaptive(light: 0x2563EB, dark: 0x60A5FA)
        case "purple": return Color.adaptive(light: 0x7C3AED, dark: 0xA78BFA)
        case "slate": return Color.adaptive(light: 0x475569, dark: 0x94A3B8)
        default: return primary
        }
    }

    public static func policyBlock(_ name: String) -> Color {
        switch name {
        case "amber": return Color.adaptive(light: 0xFDE68A, dark: 0x78490A)
        case "blue": return Color.adaptive(light: 0xBFDBFE, dark: 0x1E3A6E)
        case "purple": return Color.adaptive(light: 0xE9D5FF, dark: 0x4C1D95)
        case "slate": return Color.adaptive(light: 0xCBD5E1, dark: 0x334155)
        default: return Color.adaptive(light: 0xA7F3D0, dark: 0x115E59)
        }
    }

    public static func policyPillColors(_ name: String) -> (bg: Color, fg: Color) {
        switch name {
        case "amber": return (Color.adaptive(light: 0xFEF3C7, dark: 0x3A270B), Color.adaptive(light: 0x92400E, dark: 0xFCD34D))
        case "blue": return (Color.adaptive(light: 0xDBEAFE, dark: 0x162B4D), Color.adaptive(light: 0x1E40AF, dark: 0x93C5FD))
        case "purple": return (Color.adaptive(light: 0xF3E8FF, dark: 0x2E1A47), Color.adaptive(light: 0x6B21A8, dark: 0xD8B4FE))
        case "slate": return (Color.adaptive(light: 0xE2E8F0, dark: 0x26313E), Color.adaptive(light: 0x334155, dark: 0xCBD5E1))
        default: return (Color.adaptive(light: 0xDCFCE7, dark: 0x123524), Color.adaptive(light: 0x065F46, dark: 0x86EFAC))
        }
    }
}

public extension Color {
    init(hex: UInt32) {
        let r = Double((hex >> 16) & 0xFF) / 255.0
        let g = Double((hex >> 8) & 0xFF) / 255.0
        let b = Double(hex & 0xFF) / 255.0
        self.init(red: r, green: g, blue: b)
    }

    static func adaptive(light: UInt32, dark: UInt32) -> Color {
        Color(uiColor: UIColor.adaptive(light: light, dark: dark))
    }
}

public extension UIColor {
    convenience init(hex: UInt32) {
        let r = CGFloat((hex >> 16) & 0xFF) / 255.0
        let g = CGFloat((hex >> 8) & 0xFF) / 255.0
        let b = CGFloat(hex & 0xFF) / 255.0
        self.init(red: r, green: g, blue: b, alpha: 1.0)
    }

    static func adaptive(light: UInt32, dark: UInt32) -> UIColor {
        UIColor { traits in
            traits.userInterfaceStyle == .dark ? UIColor(hex: dark) : UIColor(hex: light)
        }
    }
}

public struct StatusPill: View {
    public let text: String
    public let kind: String

    public init(_ text: String, kind: String = "muted") {
        self.text = text
        self.kind = kind
    }

    public var body: some View {
        let colors: (Color, Color) = {
            switch kind {
            case "ok": return (FamilyTheme.okBg, FamilyTheme.okFg)
            case "warn": return (FamilyTheme.warnBg, FamilyTheme.warnFg)
            case "info": return (FamilyTheme.infoBg, FamilyTheme.infoFg)
            default: return (FamilyTheme.mutedBg, FamilyTheme.muted)
            }
        }()
        Text(text)
            .font(.caption.weight(.semibold))
            .lineLimit(1)
            .padding(.horizontal, 10)
            .padding(.vertical, 4)
            .background(colors.0)
            .foregroundColor(colors.1)
            .clipShape(Capsule())
    }
}

public struct SchoolAlertBannerCard: View {
    public let alert: SchoolAlert
    public let busy: Bool
    public let canEdit: Bool
    public let primaryLabel: String
    public let onPrimary: () -> Void
    public let onDismiss: () -> Void

    public init(
        alert: SchoolAlert,
        busy: Bool,
        canEdit: Bool,
        primaryLabel: String = "Open Live Map",
        onPrimary: @escaping () -> Void,
        onDismiss: @escaping () -> Void
    ) {
        self.alert = alert
        self.busy = busy
        self.canEdit = canEdit
        self.primaryLabel = primaryLabel
        self.onPrimary = onPrimary
        self.onDismiss = onDismiss
    }

    public var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            VStack(alignment: .leading, spacing: 3) {
                Text(FamilyPhoneHelpers.formatSchoolAlertTitle(alert))
                    .font(.subheadline.weight(.bold))
                    .foregroundColor(FamilyTheme.warnFg)
                Text(FamilyPhoneHelpers.formatSchoolAlertSubtitle(alert))
                    .font(.caption)
                    .foregroundColor(FamilyTheme.alertSubtitle)
            }
            HStack(spacing: 10) {
                Button(action: onPrimary) {
                    Text(primaryLabel)
                        .font(.caption.weight(.semibold))
                        .padding(.horizontal, 14)
                        .padding(.vertical, 7)
                        .background(FamilyTheme.alertAction)
                        .foregroundColor(.white)
                        .clipShape(Capsule())
                }
                .disabled(busy)

                if canEdit {
                    Button(action: onDismiss) {
                        Text("Dismiss")
                            .font(.caption.weight(.semibold))
                            .padding(.horizontal, 14)
                            .padding(.vertical, 7)
                            .foregroundColor(FamilyTheme.alertSubtitle)
                            .overlay(Capsule().stroke(FamilyTheme.alertBorder, lineWidth: 1))
                    }
                    .disabled(busy)
                }
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(14)
        .background(FamilyTheme.alertBg)
        .overlay(
            RoundedRectangle(cornerRadius: 16, style: .continuous)
                .stroke(FamilyTheme.alertBorder, lineWidth: 1.5)
        )
        .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
    }
}

public struct AppIconView: View {
    public let pkg: String
    public let label: String
    public let digest: String
    public var size: CGFloat = 38

    @State private var image: UIImage?

    public init(pkg: String, label: String, digest: String = "", size: CGFloat = 38) {
        self.pkg = pkg
        self.label = label
        self.digest = digest
        self.size = size
    }

    public var body: some View {
        Group {
            if let img = image ?? FamilyPhoneAPI.shared.cachedAppIcon(pkg: pkg, digest: digest) {
                Image(uiImage: img)
                    .resizable()
                    .scaledToFill()
                    .frame(width: size, height: size)
                    .clipShape(RoundedRectangle(cornerRadius: size * 0.24, style: .continuous))
            } else {
                ZStack {
                    RoundedRectangle(cornerRadius: size * 0.24, style: .continuous)
                        .fill(fallbackColor)
                    Image(systemName: fallbackSymbol)
                        .font(.system(size: size * 0.48, weight: .semibold))
                        .foregroundColor(.white)
                }
                .frame(width: size, height: size)
            }
        }
        .task(id: "\(pkg):\(digest)") {
            if let fetched = await FamilyPhoneAPI.shared.fetchAppIcon(pkg: pkg, digest: digest) {
                image = fetched
            }
        }
    }

    private var fallbackSymbol: String {
        let p = pkg.lowercased()
        let l = label.lowercased()
        if p.contains("dialer") || l == "phone" { return "phone.fill" }
        if p.contains("messaging") || l.contains("message") { return "message.fill" }
        if p.contains("camera") || l.contains("camera") { return "camera.fill" }
        if p.contains("gallery") || p.contains("photos") { return "photo.fill" }
        if p.contains("clock") || l.contains("clock") { return "clock.fill" }
        if p.contains("calc") || l.contains("calc") { return "plus.forwardslash.minus" }
        if p.contains("calendar") { return "calendar" }
        if p.contains("contact") { return "person.crop.circle.fill" }
        if p.contains("music") { return "music.note" }
        if p.contains("chrome") || p.contains("browser") { return "safari.fill" }
        if p.contains("gm") || l.contains("mail") { return "envelope.fill" }
        if p.contains("map") { return "map.fill" }
        return "app.fill"
    }

    private var fallbackColor: Color {
        let p = pkg.lowercased()
        if p.contains("dialer") { return Color(hex: 0x16A34A) }
        if p.contains("messaging") { return Color(hex: 0x2563EB) }
        if p.contains("camera") { return Color(hex: 0x334155) }
        if p.contains("gallery") || p.contains("photos") { return Color(hex: 0xDB2777) }
        if p.contains("clock") { return Color(hex: 0x0EA5E9) }
        if p.contains("calc") { return Color(hex: 0xEA580C) }
        if p.contains("music") { return Color(hex: 0xE11D48) }
        if p.contains("chrome") { return Color(hex: 0x0284C7) }
        if p.contains("gm") { return Color(hex: 0xDC2626) }
        return FamilyTheme.primary
    }
}
