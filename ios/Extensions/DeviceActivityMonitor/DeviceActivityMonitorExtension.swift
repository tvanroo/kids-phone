import DeviceActivity
import Foundation

final class DeviceActivityMonitorExtension: DeviceActivityMonitor {
    override func intervalDidStart(for activity: DeviceActivityName) {
        super.intervalDidStart(for: activity)
        ManagedSettingsEnforcer.applyCurrentState(snapshot: SharedChildStore.loadSnapshot())
    }

    override func intervalDidEnd(for activity: DeviceActivityName) {
        super.intervalDidEnd(for: activity)
        ManagedSettingsEnforcer.applyCurrentState(snapshot: SharedChildStore.loadSnapshot())
    }
}
