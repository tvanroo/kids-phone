import MapKit
import SwiftUI

// MARK: - Pure Track Interpolation Helper

/// Linearly interpolates a child's position along `points` at `targetAt` (Unix seconds).
/// Gaps strictly greater than 45 minutes (2700s) hold at the earlier point instead of bridging across missing GPS data.
public func interpolateTrack(points: [TrackPoint], targetAt: Int64) -> TrackPoint? {
    guard !points.isEmpty else { return nil }
    let sorted = points.count > 1 ? points.sorted { $0.atSec < $1.atSec } : points
    guard let first = sorted.first, let last = sorted.last else { return nil }
    if targetAt < first.atSec { return nil }
    if targetAt == first.atSec { return first }
    if targetAt >= last.atSec { return last }

    let maxInterpolationGapSec: Int64 = 45 * 60 // 2700s (45 min)

    for idx in 0..<(sorted.count - 1) {
        let a = sorted[idx]
        let b = sorted[idx + 1]
        guard targetAt >= a.atSec && targetAt <= b.atSec else { continue }
        if targetAt == a.atSec { return a }
        if targetAt == b.atSec { return b }

        let gap = b.atSec - a.atSec
        if gap <= 0 || gap > maxInterpolationGapSec {
            return a
        }

        let t = Double(targetAt - a.atSec) / Double(gap)
        let lat = a.lat + (b.lat - a.lat) * t
        let lon = a.lon + (b.lon - a.lon) * t
        let acc = Int((Double(a.acc) + Double(b.acc - a.acc) * t).rounded())
        let speed = a.speed + (b.speed - a.speed) * t
        let battery: Int
        if a.battery >= 0 && b.battery >= 0 {
            battery = Int((Double(a.battery) + Double(b.battery - a.battery) * t).rounded())
        } else {
            battery = a.battery >= 0 ? a.battery : b.battery
        }

        return TrackPoint(
            atSec: targetAt,
            lat: lat,
            lon: lon,
            acc: acc,
            speed: speed,
            battery: battery
        )
    }

    return last
}

// MARK: - Range Options

private enum MapRangeOption: Int, CaseIterable, Identifiable {
    case h6 = 6
    case h24 = 24
    case d7 = 168
    case d30 = 720

    var id: Int { rawValue }

    var label: String {
        switch self {
        case .h6: return "6h"
        case .h24: return "24h"
        case .d7: return "7d"
        case .d30: return "30d"
        }
    }
}

private struct ResolvedMapPosition: Identifiable {
    var id: String { child }
    let child: String
    let atSec: Int64
    let lat: Double
    let lon: Double
    let battery: Int

    var coordinate: CLLocationCoordinate2D {
        CLLocationCoordinate2D(latitude: lat, longitude: lon)
    }
}

// MARK: - Family Map View

/// Native iOS 17+ MapKit parent map view.
/// Never uses `UserAnnotation()` or `CLLocationManager` — parent device GPS is never requested.
public struct FamilyMapView: View {
    @ObservedObject var store: FamilyPhoneStore

    @State private var cameraPosition: MapCameraPosition = .automatic
    @State private var range: MapRangeOption = .h24
    @State private var focusedChild: String?
    @State private var tracks: [String: [TrackPoint]] = [:]
    @State private var historyLatest: [String: ChildLocation] = [:]
    @State private var isLoadingHistory = false
    @State private var hasPerformedInitialFit = false
    @State private var historyError: String?

    // Replay state
    @State private var isLiveMode = true
    @State private var isPlaying = false
    @State private var replayProgress: Double = 1.0
    @State private var playbackSpeed: Int = 1
    @State private var playbackTask: Task<Void, Never>?
    @State private var deepLinkTask: Task<Void, Never>?

    public init(store: FamilyPhoneStore) {
        self.store = store
    }

    public var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                headerRow

                if let state = store.state, !state.activeSchoolAlerts.isEmpty {
                    ForEach(state.activeSchoolAlerts) { alert in
                        SchoolAlertBannerCard(
                            alert: alert,
                            busy: store.busy,
                            canEdit: state.canEdit,
                            primaryLabel: "Locate Now",
                            onPrimary: {
                                focusAndLocate(child: alert.child, fallbackAlert: alert)
                            },
                            onDismiss: {
                                Task { await store.dismissSchoolAlert(alert.id) }
                            }
                        )
                    }
                }

                mapToolbar
                mapCard
                replayControlCard
                childChipsStrip
            }
            .padding(.horizontal, 16)
            .padding(.top, 12)
            .padding(.bottom, 24)
        }
        .background(FamilyTheme.background.ignoresSafeArea())
        .navigationTitle("")
        .navigationBarTitleDisplayMode(.inline)
        .task(id: range) {
            await loadHistory(fitIfFirst: !hasPerformedInitialFit)
        }
        .task(id: store.mapFocusChild) {
            if let target = store.mapFocusChild, !target.isEmpty {
                consumeDeepLink(target)
            }
        }
        .onChange(of: store.mapFocusChild) { _, newTarget in
            if let target = newTarget, !target.isEmpty {
                consumeDeepLink(target)
            }
        }
        .onChange(of: store.state?.revision) { _, _ in
            if !hasPerformedInitialFit && !activePositions.isEmpty {
                fitBounds(forChild: focusedChild)
                hasPerformedInitialFit = true
            }
        }
        .onDisappear {
            stopPlayback()
            deepLinkTask?.cancel()
            deepLinkTask = nil
        }
    }

    // MARK: - Subviews

    private var headerRow: some View {
        HStack(alignment: .center, spacing: 12) {
            VStack(alignment: .leading, spacing: 2) {
                HStack(spacing: 8) {
                    Text("Family Map")
                        .font(.title2.weight(.bold))
                        .foregroundColor(FamilyTheme.ink)
                    StatusPill(isLiveMode ? "Live GPS" : "Replay", kind: isLiveMode ? "ok" : "info")
                }
                Text(headerSubtitle)
                    .font(.caption)
                    .foregroundColor(FamilyTheme.muted)
            }

            Spacer(minLength: 8)

            Button {
                requestFreshLocate(child: focusedChild)
            } label: {
                HStack(spacing: 5) {
                    if store.busy || isLoadingHistory {
                        ProgressView()
                            .controlSize(.mini)
                            .tint(.white)
                    } else {
                        Image(systemName: "location.circle.fill")
                            .font(.caption.weight(.semibold))
                    }
                    Text("Locate Now")
                        .font(.caption.weight(.semibold))
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 8)
                .background(canLocate ? FamilyTheme.primaryFill : FamilyTheme.muted.opacity(0.45))
                .foregroundColor(.white)
                .clipShape(Capsule())
            }
            .disabled(!canLocate || store.busy)
        }
    }

    private var mapToolbar: some View {
        HStack(spacing: 10) {
            HStack(spacing: 4) {
                ForEach(MapRangeOption.allCases) { option in
                    let selected = option == range
                    Button {
                        guard range != option else { return }
                        range = option
                    } label: {
                        Text(option.label)
                            .font(.caption.weight(.semibold))
                            .padding(.horizontal, 10)
                            .padding(.vertical, 6)
                            .background(selected ? FamilyTheme.primaryFill : Color.clear)
                            .foregroundColor(selected ? .white : FamilyTheme.muted)
                            .clipShape(Capsule())
                    }
                }
            }
            .padding(3)
            .background(FamilyTheme.surface)
            .overlay(Capsule().stroke(FamilyTheme.border, lineWidth: 1))
            .clipShape(Capsule())

            Spacer(minLength: 4)

            Button {
                withAnimation(.easeInOut(duration: 0.35)) {
                    focusedChild = nil
                }
                fitBounds(forChild: nil)
            } label: {
                HStack(spacing: 5) {
                    Image(systemName: "arrow.up.left.and.arrow.down.right")
                        .font(.caption2.weight(.semibold))
                    Text("Fit All")
                        .font(.caption.weight(.semibold))
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 7)
                .background(FamilyTheme.surface)
                .foregroundColor(FamilyTheme.primary)
                .overlay(Capsule().stroke(FamilyTheme.border, lineWidth: 1))
                .clipShape(Capsule())
            }
        }
    }

    private var mapCard: some View {
        ZStack {
            Map(position: $cameraPosition) {
                // Enabled school zones
                ForEach(visibleSchoolZones, id: \.child) { item in
                    let coord = CLLocationCoordinate2D(latitude: item.zone.lat, longitude: item.zone.lon)
                    MapCircle(center: coord, radius: CLLocationDistance(item.zone.radiusMeters))
                        .foregroundStyle(Color(hex: 0xF59E0B).opacity(0.18))
                        .stroke(
                            Color(hex: 0xD97706),
                            style: StrokeStyle(lineWidth: 2, dash: [8, 6])
                        )

                    Annotation(
                        item.zone.label,
                        coordinate: coord,
                        anchor: .center
                    ) {
                        HStack(spacing: 4) {
                            Image(systemName: "building.columns.fill")
                                .font(.system(size: 10, weight: .bold))
                                .foregroundColor(.white)
                        }
                        .frame(width: 22, height: 22)
                        .background(Color(hex: 0xD97706))
                        .clipShape(Circle())
                        .overlay(Circle().stroke(Color.white, lineWidth: 1.5))
                        .shadow(color: Color.black.opacity(0.22), radius: 3, y: 1)
                        .accessibilityLabel("\(item.zone.label) school zone for \(item.child)")
                    }
                }

                // Historical movement polylines
                ForEach(visibleTrackChildren, id: \.self) { child in
                    let color = childColor(for: child)
                    let fullCoords = validTrackCoordinates(for: child)

                    if !isLiveMode && fullCoords.count >= 2 {
                        MapPolyline(coordinates: fullCoords)
                            .stroke(
                                color.opacity(0.32),
                                style: StrokeStyle(lineWidth: 3, lineCap: .round, lineJoin: .round, dash: [6, 6])
                            )
                    }

                    let traveled = traveledCoordinates(for: child)
                    if traveled.count >= 2 {
                        MapPolyline(coordinates: traveled)
                            .stroke(
                                color.opacity(isLiveMode ? 0.72 : 0.92),
                                style: StrokeStyle(lineWidth: 3.5, lineCap: .round, lineJoin: .round)
                            )
                    }
                }

                // Child avatar annotations
                ForEach(activePositions) { pos in
                    let color = childColor(for: pos.child)
                    let initial = String(pos.child.prefix(1)).uppercased()
                    let isFocused = focusedChild == pos.child

                    Annotation(pos.child, coordinate: pos.coordinate, anchor: .bottom) {
                        Button {
                            withAnimation(.easeInOut(duration: 0.35)) {
                                if focusedChild == pos.child {
                                    focusedChild = nil
                                    fitBounds(forChild: nil)
                                } else {
                                    focusedChild = pos.child
                                    frameCoordinate(pos.coordinate, spanDelta: 0.015)
                                }
                            }
                        } label: {
                            VStack(spacing: 4) {
                                Text(calloutLabel(for: pos))
                                    .font(.caption2.weight(.semibold))
                                    .foregroundColor(FamilyTheme.bannerFg)
                                    .lineLimit(1)
                                    .padding(.horizontal, 8)
                                    .padding(.vertical, 4)
                                    .background(FamilyTheme.bannerBg.opacity(0.94))
                                    .clipShape(Capsule())
                                    .shadow(color: Color.black.opacity(0.22), radius: 3, y: 1)

                                ZStack {
                                    Circle()
                                        .fill(color)
                                        .frame(width: isFocused ? 38 : 34, height: isFocused ? 38 : 34)
                                    Circle()
                                        .stroke(Color.white, lineWidth: isFocused ? 3 : 2.5)
                                        .frame(width: isFocused ? 38 : 34, height: isFocused ? 38 : 34)
                                    Text(initial.isEmpty ? "?" : initial)
                                        .font(.system(size: isFocused ? 16 : 14, weight: .bold))
                                        .foregroundColor(.white)
                                }
                                .shadow(color: Color.black.opacity(0.28), radius: 4, y: 2)
                            }
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
            .mapStyle(.standard(elevation: .flat))
            .mapControls {
                MapCompass()
                MapScaleView()
            }

            if activePositions.isEmpty {
                emptyMapOverlay
            } else if let historyError = historyError {
                VStack {
                    HStack(spacing: 6) {
                        Image(systemName: "exclamationmark.triangle.fill")
                            .font(.caption2)
                            .foregroundColor(FamilyTheme.warnFg)
                        Text(historyError)
                            .font(.caption2.weight(.medium))
                            .foregroundColor(FamilyTheme.warnFg)
                            .lineLimit(1)
                    }
                    .padding(.horizontal, 10)
                    .padding(.vertical, 5)
                    .background(FamilyTheme.warnBg.opacity(0.96))
                    .clipShape(Capsule())
                    .padding(.top, 10)
                    Spacer()
                }
            }
        }
        .frame(height: 360)
        .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 16, style: .continuous)
                .stroke(FamilyTheme.border, lineWidth: 1)
        )
        .shadow(color: Color.black.opacity(0.05), radius: 8, y: 3)
    }

    private var emptyMapOverlay: some View {
        VStack(spacing: 10) {
            if isLoadingHistory {
                ProgressView()
                    .tint(FamilyTheme.primary)
            } else {
                Image(systemName: "location.slash")
                    .font(.title2)
                    .foregroundColor(FamilyTheme.muted)
            }
            Text("Waiting for first GPS check-in")
                .font(.subheadline.weight(.semibold))
                .foregroundColor(FamilyTheme.ink)
            Text("Positions appear automatically after a child's phone reports its location.")
                .font(.caption)
                .foregroundColor(FamilyTheme.muted)
                .multilineTextAlignment(.center)
                .padding(.horizontal, 12)

            Button {
                requestFreshLocate(child: focusedChild)
            } label: {
                Text("Request Live GPS Now")
                    .font(.caption.weight(.semibold))
                    .padding(.horizontal, 14)
                    .padding(.vertical, 8)
                    .background(canLocate ? FamilyTheme.primaryFill : FamilyTheme.muted.opacity(0.45))
                    .foregroundColor(.white)
                    .clipShape(Capsule())
            }
            .disabled(!canLocate || store.busy)
        }
        .padding(18)
        .frame(maxWidth: 290)
        .background(FamilyTheme.surface.opacity(0.95))
        .overlay(
            RoundedRectangle(cornerRadius: 16, style: .continuous)
                .stroke(FamilyTheme.border, lineWidth: 1)
        )
        .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
        .shadow(color: Color.black.opacity(0.08), radius: 10, y: 4)
    }

    private var replayControlCard: some View {
        VStack(spacing: 10) {
            HStack(spacing: 8) {
                Button {
                    togglePlayback()
                } label: {
                    HStack(spacing: 5) {
                        Image(systemName: isPlaying ? "pause.fill" : "play.fill")
                            .font(.caption2.weight(.bold))
                        Text(isPlaying ? "Pause" : "Replay")
                            .font(.caption.weight(.semibold))
                    }
                    .padding(.horizontal, 12)
                    .padding(.vertical, 6)
                    .background(canReplay ? FamilyTheme.primaryFill : FamilyTheme.mutedBg)
                    .foregroundColor(canReplay ? .white : FamilyTheme.muted)
                    .clipShape(Capsule())
                }
                .disabled(!canReplay)

                Button {
                    cycleSpeed()
                } label: {
                    Text("\(playbackSpeed)×")
                        .font(.caption.weight(.bold).monospacedDigit())
                        .padding(.horizontal, 10)
                        .padding(.vertical, 6)
                        .background(FamilyTheme.primarySoft)
                        .foregroundColor(FamilyTheme.primary)
                        .clipShape(Capsule())
                }
                .disabled(!canReplay)

                Spacer(minLength: 4)

                Text(timestampBannerLabel)
                    .font(.caption.weight(.semibold).monospacedDigit())
                    .foregroundColor(isLiveMode ? FamilyTheme.okFg : FamilyTheme.ink)
                    .lineLimit(1)

                Button {
                    snapToLive()
                } label: {
                    Text("Live")
                        .font(.caption.weight(.semibold))
                        .padding(.horizontal, 10)
                        .padding(.vertical, 6)
                        .background(isLiveMode ? FamilyTheme.okBg : FamilyTheme.mutedBg)
                        .foregroundColor(isLiveMode ? FamilyTheme.okFg : FamilyTheme.muted)
                        .clipShape(Capsule())
                }
            }

            Slider(
                value: Binding(
                    get: { isLiveMode ? 1.0 : replayProgress },
                    set: { newValue in
                        if newValue >= 0.998 {
                            snapToLive()
                        } else {
                            if isPlaying { stopPlayback() }
                            isLiveMode = false
                            replayProgress = max(0.0, min(1.0, newValue))
                        }
                    }
                ),
                in: 0.0...1.0
            )
            .tint(isLiveMode ? FamilyTheme.primary : Color(hex: 0x2563EB))
            .disabled(!canReplay)
        }
        .padding(12)
        .background(FamilyTheme.surface)
        .overlay(
            RoundedRectangle(cornerRadius: 16, style: .continuous)
                .stroke(FamilyTheme.border, lineWidth: 1)
        )
        .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
    }

    private var childChipsStrip: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                let allSelected = focusedChild == nil
                Button {
                    withAnimation(.easeInOut(duration: 0.35)) {
                        focusedChild = nil
                    }
                    fitBounds(forChild: nil)
                } label: {
                    HStack(spacing: 6) {
                        Image(systemName: "person.2.fill")
                            .font(.caption2)
                        Text("All Kids (\(allChildNames.count))")
                            .font(.caption.weight(.semibold))
                    }
                    .padding(.horizontal, 12)
                    .padding(.vertical, 8)
                    .background(allSelected ? FamilyTheme.primaryFill : FamilyTheme.surface)
                    .foregroundColor(allSelected ? .white : FamilyTheme.ink)
                    .overlay(
                        Capsule().stroke(allSelected ? FamilyTheme.primaryFill : FamilyTheme.border, lineWidth: 1)
                    )
                    .clipShape(Capsule())
                }

                ForEach(allChildNames, id: \.self) { child in
                    let isSelected = focusedChild == child
                    let color = childColor(for: child)
                    let pos = positionForChild(child)

                    Button {
                        withAnimation(.easeInOut(duration: 0.35)) {
                            focusedChild = child
                        }
                        if let pos = pos {
                            frameCoordinate(pos.coordinate, spanDelta: 0.015)
                        } else {
                            fitBounds(forChild: child)
                        }
                    } label: {
                        HStack(spacing: 6) {
                            Circle()
                                .fill(isSelected ? Color.white : color)
                                .frame(width: 8, height: 8)
                            VStack(alignment: .leading, spacing: 1) {
                                Text(child)
                                    .font(.caption.weight(.semibold))
                                    .lineLimit(1)
                                Text(chipSubtitle(for: pos))
                                    .font(.caption2.monospacedDigit())
                                    .opacity(isSelected ? 0.9 : 0.75)
                                    .lineLimit(1)
                            }
                        }
                        .padding(.horizontal, 12)
                        .padding(.vertical, 6)
                        .background(isSelected ? FamilyTheme.primaryFill : FamilyTheme.surface)
                        .foregroundColor(isSelected ? .white : FamilyTheme.ink)
                        .overlay(
                            Capsule().stroke(isSelected ? FamilyTheme.primaryFill : FamilyTheme.border, lineWidth: 1)
                        )
                        .clipShape(Capsule())
                    }
                }
            }
            .padding(.vertical, 2)
        }
    }

    // MARK: - Computed Data

    private var canLocate: Bool {
        store.state?.canEdit ?? false
    }

    private var headerSubtitle: String {
        if let child = focusedChild {
            return isLiveMode ? "Focused on \(child) · live check-ins" : "Replaying \(child)'s route (\(range.label))"
        }
        return isLiveMode ? "Last known locations & school zones" : "Replaying \(range.label) movement history"
    }

    private var allChildNames: [String] {
        var names = Set<String>()
        if let state = store.state {
            names.formUnion(state.childNames)
            names.formUnion(state.latestLocations.keys)
        }
        names.formUnion(historyLatest.keys)
        names.formUnion(tracks.keys)
        return names.sorted()
    }

    private var visibleTrackChildren: [String] {
        if let focus = focusedChild {
            return tracks[focus] != nil ? [focus] : []
        }
        return allChildNames.filter { tracks[$0] != nil }
    }

    private var visibleSchoolZones: [(child: String, zone: SchoolZone)] {
        guard let zones = store.state?.schoolZones else { return [] }
        return zones.keys.sorted().compactMap { child in
            guard focusedChild == nil || focusedChild == child,
                  let zone = zones[child],
                  zone.enabled,
                  isValidCoordinate(lat: zone.lat, lon: zone.lon) else {
                return nil
            }
            return (child: child, zone: zone)
        }
    }

    private var replayTimeBounds: (minT: Int64, maxT: Int64)? {
        let sourceChildren: [String] = {
            if let focus = focusedChild, let pts = tracks[focus], !pts.isEmpty {
                return [focus]
            }
            return Array(tracks.keys)
        }()
        var minT: Int64?
        var maxT: Int64?
        for child in sourceChildren {
            guard let pts = tracks[child] else { continue }
            for pt in pts where isValidCoordinate(lat: pt.lat, lon: pt.lon) {
                minT = minT.map { min($0, pt.atSec) } ?? pt.atSec
                maxT = maxT.map { max($0, pt.atSec) } ?? pt.atSec
            }
        }
        guard let lo = minT, let hi = maxT else { return nil }
        return (lo, hi)
    }

    private var canReplay: Bool {
        guard let bounds = replayTimeBounds else { return false }
        return bounds.maxT > bounds.minT
    }

    private var scrubAtSec: Int64 {
        guard let bounds = replayTimeBounds else {
            return Int64(Date().timeIntervalSince1970)
        }
        if isLiveMode || bounds.maxT <= bounds.minT {
            return bounds.maxT
        }
        let clamped = max(0.0, min(1.0, replayProgress))
        return bounds.minT + Int64((Double(bounds.maxT - bounds.minT) * clamped).rounded())
    }

    private var timestampBannerLabel: String {
        if isLiveMode {
            return "Now · Live locations"
        }
        return formatFullTimestamp(scrubAtSec)
    }

    private var activePositions: [ResolvedMapPosition] {
        let candidates = focusedChild.map { [$0] } ?? allChildNames
        return candidates.compactMap { positionForChild($0) }
    }

    private func positionForChild(_ child: String) -> ResolvedMapPosition? {
        if !isLiveMode {
            guard let pts = tracks[child], !pts.isEmpty,
                  let interp = interpolateTrack(points: pts, targetAt: scrubAtSec),
                  isValidCoordinate(lat: interp.lat, lon: interp.lon) else {
                return nil
            }
            return ResolvedMapPosition(
                child: child,
                atSec: interp.atSec,
                lat: interp.lat,
                lon: interp.lon,
                battery: interp.battery
            )
        }

        // Live mode: pick freshest valid coordinate across store state, history latest, and last track point.
        var best: ResolvedMapPosition?
        if let loc = store.state?.latestLocations[child], isValidCoordinate(lat: loc.lat, lon: loc.lon) {
            best = ResolvedMapPosition(child: child, atSec: loc.atSec, lat: loc.lat, lon: loc.lon, battery: loc.battery)
        }
        if let loc = historyLatest[child], isValidCoordinate(lat: loc.lat, lon: loc.lon) {
            if best == nil || loc.atSec >= best!.atSec {
                best = ResolvedMapPosition(child: child, atSec: loc.atSec, lat: loc.lat, lon: loc.lon, battery: loc.battery)
            }
        }
        if let last = tracks[child]?.last, isValidCoordinate(lat: last.lat, lon: last.lon) {
            if best == nil || last.atSec >= best!.atSec {
                best = ResolvedMapPosition(child: child, atSec: last.atSec, lat: last.lat, lon: last.lon, battery: last.battery)
            }
        }
        return best
    }

    private func validTrackCoordinates(for child: String) -> [CLLocationCoordinate2D] {
        guard let pts = tracks[child] else { return [] }
        return pts
            .filter { isValidCoordinate(lat: $0.lat, lon: $0.lon) }
            .map { CLLocationCoordinate2D(latitude: $0.lat, longitude: $0.lon) }
    }

    private func traveledCoordinates(for child: String) -> [CLLocationCoordinate2D] {
        guard let pts = tracks[child] else { return [] }
        let valid = pts.filter { isValidCoordinate(lat: $0.lat, lon: $0.lon) }
        if isLiveMode {
            return valid.map { CLLocationCoordinate2D(latitude: $0.lat, longitude: $0.lon) }
        }
        let target = scrubAtSec
        var coords = valid
            .filter { $0.atSec <= target }
            .map { CLLocationCoordinate2D(latitude: $0.lat, longitude: $0.lon) }
        if let interp = interpolateTrack(points: valid, targetAt: target),
           isValidCoordinate(lat: interp.lat, lon: interp.lon) {
            let interpCoord = CLLocationCoordinate2D(latitude: interp.lat, longitude: interp.lon)
            if let last = coords.last {
                if abs(last.latitude - interpCoord.latitude) > 1e-6 || abs(last.longitude - interpCoord.longitude) > 1e-6 {
                    coords.append(interpCoord)
                }
            } else {
                coords.append(interpCoord)
            }
        }
        return coords
    }

    private func childColor(for child: String) -> Color {
        let palette = FamilyTheme.childPalette
        guard !palette.isEmpty else { return FamilyTheme.primary }
        if let idx = allChildNames.firstIndex(of: child) {
            return palette[idx % palette.count]
        }
        let hash = child.unicodeScalars.reduce(0) { $0 + Int($1.value) }
        return palette[hash % palette.count]
    }

    private func isValidCoordinate(lat: Double, lon: Double) -> Bool {
        lat.isFinite && lon.isFinite &&
        (-90.0...90.0).contains(lat) &&
        (-180.0...180.0).contains(lon) &&
        !(lat == 0 && lon == 0)
    }

    // MARK: - Formatting

    private var activeTimeZone: TimeZone {
        if let tzId = store.state?.timezone, !tzId.isEmpty, let tz = TimeZone(identifier: tzId) {
            return tz
        }
        return .current
    }

    private func formatShortTime(_ sec: Int64) -> String {
        let date = Date(timeIntervalSince1970: TimeInterval(sec))
        let is24h = store.state?.is24h ?? false
        var cal = Calendar.current
        cal.timeZone = activeTimeZone
        let df = DateFormatter()
        df.timeZone = activeTimeZone
        if cal.isDateInToday(date) {
            df.dateFormat = is24h ? "HH:mm" : "h:mm a"
        } else {
            df.dateFormat = is24h ? "EEE HH:mm" : "EEE h:mm a"
        }
        return df.string(from: date)
    }

    private func formatFullTimestamp(_ sec: Int64) -> String {
        let date = Date(timeIntervalSince1970: TimeInterval(sec))
        let is24h = store.state?.is24h ?? false
        let df = DateFormatter()
        df.timeZone = activeTimeZone
        df.dateFormat = is24h ? "MMM d, HH:mm" : "MMM d, h:mm a"
        return df.string(from: date)
    }

    private func calloutLabel(for pos: ResolvedMapPosition) -> String {
        var parts = [pos.child, formatShortTime(pos.atSec)]
        if pos.battery >= 0 {
            parts.append("\(pos.battery)%")
        }
        return parts.joined(separator: " · ")
    }

    private func chipSubtitle(for pos: ResolvedMapPosition?) -> String {
        guard let pos = pos else { return "No GPS" }
        if pos.battery >= 0 {
            return "\(formatShortTime(pos.atSec)) · \(pos.battery)%"
        }
        return formatShortTime(pos.atSec)
    }

    // MARK: - Actions & Camera

    private func loadHistory(fitIfFirst: Bool) async {
        isLoadingHistory = true
        historyError = nil
        defer { isLoadingHistory = false }
        do {
            let result = try await FamilyPhoneAPI.shared.fetchLocationHistory(hours: range.rawValue)
            var sortedTracks: [String: [TrackPoint]] = [:]
            for (child, pts) in result.tracks {
                sortedTracks[child] = pts.sorted { $0.atSec < $1.atSec }
            }
            tracks = sortedTracks
            historyLatest = result.latest
            if !canReplay {
                snapToLive()
            }
            if fitIfFirst && (!activePositions.isEmpty || !visibleSchoolZones.isEmpty) {
                fitBounds(forChild: focusedChild)
                hasPerformedInitialFit = true
            }
        } catch {
            historyError = error.localizedDescription
        }
    }

    private func requestFreshLocate(child: String?) {
        guard canLocate else { return }
        Task {
            await store.locateNow(child: child)
            await loadHistory(fitIfFirst: false)
        }
    }

    private func focusAndLocate(child: String, fallbackAlert: SchoolAlert? = nil) {
        stopPlayback()
        isLiveMode = true
        replayProgress = 1.0
        focusedChild = child

        if let pos = positionForChild(child) {
            frameCoordinate(pos.coordinate, spanDelta: 0.015)
            hasPerformedInitialFit = true
        } else if let alert = fallbackAlert, isValidCoordinate(lat: alert.lat, lon: alert.lon) {
            frameCoordinate(CLLocationCoordinate2D(latitude: alert.lat, longitude: alert.lon), spanDelta: 0.015)
            hasPerformedInitialFit = true
        } else {
            fitBounds(forChild: child)
        }

        deepLinkTask?.cancel()
        deepLinkTask = Task {
            if canLocate {
                await store.locateNow(child: child)
            }
            await loadHistory(fitIfFirst: false)
            guard !Task.isCancelled else { return }
            if let pos = positionForChild(child) {
                frameCoordinate(pos.coordinate, spanDelta: 0.015)
                hasPerformedInitialFit = true
            }
        }
    }

    private func consumeDeepLink(_ target: String) {
        store.mapFocusChild = nil
        let matchingAlert = store.state?.activeSchoolAlerts.first { $0.child == target }
        focusAndLocate(child: target, fallbackAlert: matchingAlert)
    }

    private func frameCoordinate(_ coord: CLLocationCoordinate2D, spanDelta: Double) {
        guard isValidCoordinate(lat: coord.latitude, lon: coord.longitude) else { return }
        let region = MKCoordinateRegion(
            center: coord,
            span: MKCoordinateSpan(latitudeDelta: spanDelta, longitudeDelta: spanDelta)
        )
        withAnimation(.easeInOut(duration: 0.4)) {
            cameraPosition = .region(region)
        }
    }

    private func fitBounds(forChild child: String?) {
        var coords: [CLLocationCoordinate2D] = []
        if let child = child {
            if let pos = positionForChild(child) {
                coords.append(pos.coordinate)
            }
            if let zone = store.state?.schoolZones[child], zone.enabled,
               isValidCoordinate(lat: zone.lat, lon: zone.lon) {
                coords.append(CLLocationCoordinate2D(latitude: zone.lat, longitude: zone.lon))
            }
        } else {
            coords.append(contentsOf: allChildNames.compactMap { positionForChild($0)?.coordinate })
            if let zones = store.state?.schoolZones {
                for zone in zones.values where zone.enabled && isValidCoordinate(lat: zone.lat, lon: zone.lon) {
                    coords.append(CLLocationCoordinate2D(latitude: zone.lat, longitude: zone.lon))
                }
            }
        }

        guard let first = coords.first else {
            withAnimation(.easeInOut(duration: 0.35)) {
                cameraPosition = .automatic
            }
            return
        }
        if coords.count == 1 {
            frameCoordinate(first, spanDelta: 0.015)
            return
        }

        var minLat = first.latitude
        var maxLat = first.latitude
        var minLon = first.longitude
        var maxLon = first.longitude
        for c in coords.dropFirst() {
            minLat = min(minLat, c.latitude)
            maxLat = max(maxLat, c.latitude)
            minLon = min(minLon, c.longitude)
            maxLon = max(maxLon, c.longitude)
        }

        let center = CLLocationCoordinate2D(
            latitude: (minLat + maxLat) / 2.0,
            longitude: (minLon + maxLon) / 2.0
        )
        let latSpan = max(0.012, (maxLat - minLat) * 1.45)
        let lonSpan = max(0.012, (maxLon - minLon) * 1.45)
        let region = MKCoordinateRegion(
            center: center,
            span: MKCoordinateSpan(latitudeDelta: min(latSpan, 140), longitudeDelta: min(lonSpan, 180))
        )
        withAnimation(.easeInOut(duration: 0.4)) {
            cameraPosition = .region(region)
        }
    }

    // MARK: - Playback Controls

    private func togglePlayback() {
        guard canReplay else { return }
        if isPlaying {
            stopPlayback()
            return
        }
        if isLiveMode || replayProgress >= 0.998 {
            replayProgress = 0.0
        }
        isLiveMode = false
        isPlaying = true
        startPlaybackLoop()
    }

    private func cycleSpeed() {
        switch playbackSpeed {
        case 1: playbackSpeed = 4
        case 4: playbackSpeed = 16
        default: playbackSpeed = 1
        }
    }

    private func snapToLive() {
        stopPlayback()
        isLiveMode = true
        replayProgress = 1.0
    }

    private func startPlaybackLoop() {
        playbackTask?.cancel()
        playbackTask = Task {
            let tickSeconds = 0.05
            let baseDurationSeconds = 20.0
            let sleepNs = UInt64(tickSeconds * 1_000_000_000)

            while !Task.isCancelled {
                try? await Task.sleep(nanoseconds: sleepNs)
                guard !Task.isCancelled else { break }

                let step = (tickSeconds * Double(playbackSpeed)) / baseDurationSeconds
                let next = replayProgress + step
                if next >= 0.998 {
                    snapToLive()
                    break
                } else {
                    replayProgress = next
                }
            }
        }
    }

    private func stopPlayback() {
        isPlaying = false
        playbackTask?.cancel()
        playbackTask = nil
    }
}
