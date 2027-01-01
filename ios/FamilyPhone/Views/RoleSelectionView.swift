import SwiftUI

public struct RoleSelectionView: View {
    public let onSelectParent: () -> Void
    public let onSelectChild: () -> Void

    public init(
        onSelectParent: @escaping () -> Void,
        onSelectChild: @escaping () -> Void
    ) {
        self.onSelectParent = onSelectParent
        self.onSelectChild = onSelectChild
    }

    public var body: some View {
        ZStack {
            FamilyTheme.background
                .ignoresSafeArea()

            ScrollView {
                VStack(spacing: 22) {
                    VStack(spacing: 10) {
                        ZStack {
                            RoundedRectangle(cornerRadius: 20, style: .continuous)
                                .fill(Color.white.opacity(0.14))
                                .frame(width: 68, height: 68)
                            Image(systemName: "checkmark.shield.fill")
                                .font(.system(size: 34, weight: .semibold))
                                .foregroundColor(.white)
                        }
                        Text("Family Phone")
                            .font(.largeTitle.weight(.bold))
                            .foregroundColor(.white)
                        Text("Choose how this iPhone will be used")
                            .font(.subheadline)
                            .foregroundColor(.white.opacity(0.88))
                            .multilineTextAlignment(.center)
                    }
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 32)
                    .padding(.horizontal, 20)
                    .background(FamilyTheme.primaryFill)
                    .clipShape(RoundedRectangle(cornerRadius: 24, style: .continuous))

                    VStack(spacing: 14) {
                        roleCard(
                            icon: "person.2.fill",
                            title: "This is a Parent's iPhone",
                            subtitle: "Manage schedules, approve apps and extra time, view the live Family Map, and get School Hours alerts.",
                            badge: "Parent Companion",
                            isPrimary: true,
                            action: onSelectParent
                        )

                        roleCard(
                            icon: "iphone.gen3",
                            title: "This is a Child's iPhone",
                            subtitle: "Pair with your family household to enforce Screen Time schedules, share location on the Family Map, and request extra time.",
                            badge: "Child Mode · Screen Time",
                            isPrimary: false,
                            action: onSelectChild
                        )
                    }

                    Text("You can switch roles before pairing or later from Parent Controls.")
                        .font(.caption)
                        .foregroundColor(FamilyTheme.muted)
                        .multilineTextAlignment(.center)
                        .padding(.horizontal, 12)
                }
                .padding(.horizontal, 18)
                .padding(.vertical, 28)
                .frame(maxWidth: 460)
            }
        }
    }

    private func roleCard(
        icon: String,
        title: String,
        subtitle: String,
        badge: String,
        isPrimary: Bool,
        action: @escaping () -> Void
    ) -> some View {
        Button(action: action) {
            VStack(alignment: .leading, spacing: 10) {
                HStack(spacing: 12) {
                    ZStack {
                        RoundedRectangle(cornerRadius: 12, style: .continuous)
                            .fill(isPrimary ? FamilyTheme.primarySoft : FamilyTheme.infoBg)
                            .frame(width: 44, height: 44)
                        Image(systemName: icon)
                            .font(.system(size: 19, weight: .semibold))
                            .foregroundColor(isPrimary ? FamilyTheme.primary : FamilyTheme.infoFg)
                    }

                    VStack(alignment: .leading, spacing: 3) {
                        Text(badge)
                            .font(.caption2.weight(.bold))
                            .foregroundColor(isPrimary ? FamilyTheme.primary : FamilyTheme.infoFg)
                        Text(title)
                            .font(.headline)
                            .foregroundColor(FamilyTheme.ink)
                    }
                    Spacer()
                    Image(systemName: "chevron.right")
                        .font(.caption.weight(.bold))
                        .foregroundColor(FamilyTheme.muted)
                }

                Text(subtitle)
                    .font(.subheadline)
                    .foregroundColor(FamilyTheme.muted)
                    .multilineTextAlignment(.leading)
                    .fixedSize(horizontal: false, vertical: true)
            }
            .padding(18)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(FamilyTheme.surface)
            .overlay(
                RoundedRectangle(cornerRadius: 20, style: .continuous)
                    .stroke(isPrimary ? FamilyTheme.primary.opacity(0.45) : FamilyTheme.border, lineWidth: isPrimary ? 1.5 : 1)
            )
            .clipShape(RoundedRectangle(cornerRadius: 20, style: .continuous))
            .shadow(color: Color.black.opacity(0.04), radius: 8, y: 3)
        }
        .buttonStyle(.plain)
    }
}
