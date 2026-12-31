import SwiftUI

public enum FamilyTheme {
    public static let primary = Color(hex: 0x004541)
    public static let primarySoft = Color(hex: 0xE0F2F0)
    public static let background = Color(hex: 0xF4F7F6)
    public static let surface = Color.white
    public static let ink = Color(hex: 0x141D1C)
    public static let muted = Color(hex: 0x52615E)
    public static let border = Color(hex: 0xD5E0DD)

    public static let okBg = Color(hex: 0xDCFCE7)
    public static let okFg = Color(hex: 0x14532D)
    public static let warnBg = Color(hex: 0xFEF3C7)
    public static let warnFg = Color(hex: 0x78350F)
    public static let alertBg = Color(hex: 0xFFFBEB)
    public static let alertBorder = Color(hex: 0xD97706)
    public static let alertAction = Color(hex: 0xB45309)
    public static let mutedBg = Color(hex: 0xE3ECE9)
    public static let danger = Color(hex: 0xB91C1C)

    public static let childPalette: [Color] = [
        Color(hex: 0x004541),
        Color(hex: 0xC2410C),
        Color(hex: 0x1D4ED8),
        Color(hex: 0x7E22CE),
        Color(hex: 0xBE123C),
        Color(hex: 0x15803D),
    ]

    public static func policyAccent(_ name: String) -> Color {
        switch name {
        case "amber": return Color(hex: 0xD97706)
        case "blue": return Color(hex: 0x2563EB)
        case "purple": return Color(hex: 0x7C3AED)
        case "slate": return Color(hex: 0x475569)
        default: return primary
        }
    }

    public static func policyBlock(_ name: String) -> Color {
        switch name {
        case "amber": return Color(hex: 0xFDE68A)
        case "blue": return Color(hex: 0xBFDBFE)
        case "purple": return Color(hex: 0xE9D5FF)
        case "slate": return Color(hex: 0xCBD5E1)
        default: return Color(hex: 0xA7F3D0)
        }
    }

    public static func policyPillColors(_ name: String) -> (bg: Color, fg: Color) {
        switch name {
        case "amber": return (Color(hex: 0xFEF3C7), Color(hex: 0x92400E))
        case "blue": return (Color(hex: 0xDBEAFE), Color(hex: 0x1E40AF))
        case "purple": return (Color(hex: 0xF3E8FF), Color(hex: 0x6B21A8))
        case "slate": return (Color(hex: 0xE2E8F0), Color(hex: 0x334155))
        default: return (Color(hex: 0xDCFCE7), Color(hex: 0x065F46))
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
            case "info": return (Color(hex: 0xDBEAFE), Color(hex: 0x1E3A8A))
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
                    .foregroundColor(Color(hex: 0x92400E))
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
                            .foregroundColor(Color(hex: 0x92400E))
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
