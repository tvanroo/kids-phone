import CoreLocation
import Foundation
import UIKit

// MARK: - Offline-Buffered Location Queue (Pure Unit-Testable)

public final class ChildLocationBuffer: @unchecked Sendable {
    public static let maxPoints = 1000
    public static let minSpacingSeconds: Int64 = 30

    private let lock = NSLock()
    private let fileURL: URL?
    private var samples: [ChildLocationSample] = []

    public init(fileURL: URL? = ChildLocationBuffer.defaultFileURL()) {
        self.fileURL = fileURL
        self.samples = Self.load(from: fileURL)
    }

    public static func defaultFileURL() -> URL? {
        guard let dir = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first else {
            return nil
        }
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir.appendingPathComponent("child_location_queue.json")
    }

    public var count: Int {
        lock.lock()
        defer { lock.unlock() }
        return samples.count
    }

    @discardableResult
    public func append(_ sample: ChildLocationSample, force: Bool = false) -> Bool {
        lock.lock()
        defer { lock.unlock() }
        if !force, let last = samples.last, abs(sample.at - last.at) < Self.minSpacingSeconds {
            return false
        }
        samples.append(sample)
        samples.sort { $0.at < $1.at }
        if samples.count > Self.maxPoints {
            samples.removeFirst(samples.count - Self.maxPoints)
        }
        saveLocked()
        return true
    }

    public func batch(limit: Int = ChildSyncAPI.maxLocationBatch) -> [ChildLocationSample] {
        lock.lock()
        defer { lock.unlock() }
        return Array(samples.prefix(max(0, limit)))
    }

    public func prune(upToAckedAt ackedAt: Int64) {
        guard ackedAt > 0 else { return }
        lock.lock()
        defer { lock.unlock() }
        let before = samples.count
        samples.removeAll { $0.at <= ackedAt }
        if samples.count != before {
            saveLocked()
        }
    }

    public func clear() {
        lock.lock()
        defer { lock.unlock() }
        samples.removeAll()
        if let url = fileURL {
            try? FileManager.default.removeItem(at: url)
        }
    }

    private func saveLocked() {
        guard let url = fileURL else { return }
        if let data = try? JSONEncoder().encode(samples) {
            try? data.write(to: url, options: .atomic)
        }
    }

    private static func load(from url: URL?) -> [ChildLocationSample] {
        guard let url = url,
              let data = try? Data(contentsOf: url),
              let decoded = try? JSONDecoder().decode([ChildLocationSample].self, from: data) else {
            return []
        }
        return decoded
    }
}

// MARK: - CoreLocation Manager (Only activated inside Child Mode)

@MainActor
public final class ChildLocationManager: NSObject, ObservableObject, CLLocationManagerDelegate {
    @Published public private(set) var authorizationState: String = "notDetermined"
    @Published public private(set) var lastLocation: ChildLocationSample?
    @Published public private(set) var bufferedCount: Int = 0

    public let buffer = ChildLocationBuffer()
    public var onNewFix: ((ChildLocationSample, Bool) -> Void)?

    private let manager = CLLocationManager()
    private var pendingForceFlush = false
    private var isTracking = false

    public override init() {
        super.init()
        manager.delegate = self
        manager.desiredAccuracy = kCLLocationAccuracyHundredMeters
        manager.distanceFilter = 40
        manager.pausesLocationUpdatesAutomatically = false
        updateAuthorizationState(manager.authorizationStatus)
        bufferedCount = buffer.count
    }

    public func refreshStatus() {
        updateAuthorizationState(manager.authorizationStatus)
        bufferedCount = buffer.count
    }

    public func requestWhenInUse() {
        manager.requestWhenInUseAuthorization()
    }

    public func requestAlways() {
        manager.requestAlwaysAuthorization()
    }

    public func startIfAuthorized() {
        let status = manager.authorizationStatus
        updateAuthorizationState(status)
        guard status == .authorizedAlways || status == .authorizedWhenInUse else { return }
        UIDevice.current.isBatteryMonitoringEnabled = true
        if status == .authorizedAlways && Self.hasLocationBackgroundMode() {
            manager.allowsBackgroundLocationUpdates = true
            manager.showsBackgroundLocationIndicator = false
            manager.startMonitoringSignificantLocationChanges()
        } else {
            manager.allowsBackgroundLocationUpdates = false
        }
        if !isTracking {
            manager.startUpdatingLocation()
            isTracking = true
        }
    }

    public func stopTracking() {
        manager.stopUpdatingLocation()
        manager.stopMonitoringSignificantLocationChanges()
        if Self.hasLocationBackgroundMode() {
            manager.allowsBackgroundLocationUpdates = false
        }
        isTracking = false
    }

    public func requestImmediateFix() {
        let status = manager.authorizationStatus
        guard status == .authorizedAlways || status == .authorizedWhenInUse else { return }
        UIDevice.current.isBatteryMonitoringEnabled = true
        pendingForceFlush = true
        manager.requestLocation()
    }

    private func updateAuthorizationState(_ status: CLAuthorizationStatus) {
        switch status {
        case .authorizedAlways:
            authorizationState = "background"
        case .authorizedWhenInUse:
            authorizationState = "foreground"
        case .denied, .restricted:
            authorizationState = "denied"
        case .notDetermined:
            authorizationState = "notDetermined"
        @unknown default:
            authorizationState = "notDetermined"
        }
    }

    private func currentBatteryPercent() -> Int {
        UIDevice.current.isBatteryMonitoringEnabled = true
        let lvl = UIDevice.current.batteryLevel
        if lvl < 0 || !lvl.isFinite { return -1 }
        return max(0, min(100, Int((lvl * 100.0).rounded())))
    }

    private static func hasLocationBackgroundMode() -> Bool {
        guard let modes = Bundle.main.object(forInfoDictionaryKey: "UIBackgroundModes") as? [String] else {
            return false
        }
        return modes.contains("location")
    }

    // MARK: - CLLocationManagerDelegate

    nonisolated public func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        let status = manager.authorizationStatus
        Task { @MainActor in
            self.updateAuthorizationState(status)
            if status == .authorizedAlways || status == .authorizedWhenInUse {
                self.startIfAuthorized()
            } else {
                self.stopTracking()
            }
        }
    }

    nonisolated public func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        guard let loc = locations.last, loc.horizontalAccuracy >= 0 else { return }
        let sampleLat = loc.coordinate.latitude
        let sampleLon = loc.coordinate.longitude
        let sampleAcc = max(0, min(5000, Int(loc.horizontalAccuracy.rounded())))
        let sampleSpeed = max(0.0, loc.speed.isFinite ? loc.speed : 0.0)
        let sampleAt = Int64(loc.timestamp.timeIntervalSince1970)

        Task { @MainActor in
            let sample = ChildLocationSample(
                at: sampleAt,
                lat: (sampleLat * 1_000_000).rounded() / 1_000_000,
                lon: (sampleLon * 1_000_000).rounded() / 1_000_000,
                acc: sampleAcc,
                speed: (sampleSpeed * 100).rounded() / 100,
                battery: self.currentBatteryPercent()
            )
            let forced = self.pendingForceFlush
            self.pendingForceFlush = false
            self.lastLocation = sample
            let added = self.buffer.append(sample, force: forced)
            self.bufferedCount = self.buffer.count
            if added || forced {
                self.onNewFix?(sample, forced)
            }
        }
    }

    nonisolated public func locationManager(_ manager: CLLocationManager, didFailWithError error: Error) {
        Task { @MainActor in
            self.pendingForceFlush = false
        }
    }
}
