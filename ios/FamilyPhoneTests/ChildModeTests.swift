import XCTest
@testable import FamilyPhone

final class ChildModeTests: XCTestCase {

    // MARK: - DeviceRole Auto-Migration

    func testDeviceRoleAutoMigratesExistingParentSession() {
        let suiteName = "app.familyphone.test.role.\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: suiteName)!
        defer { defaults.removePersistentDomain(forName: suiteName) }

        let role = DeviceRoleStore.currentRole(defaults: defaults, hasParentSession: true, hasChildDevice: false)
        XCTAssertEqual(role, .parent)
        XCTAssertEqual(defaults.string(forKey: DeviceRoleStore.roleKey), "parent")
    }

    func testDeviceRoleFreshInstallReturnsNil() {
        let suiteName = "app.familyphone.test.role.\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: suiteName)!
        defer { defaults.removePersistentDomain(forName: suiteName) }

        let role = DeviceRoleStore.currentRole(defaults: defaults, hasParentSession: false, hasChildDevice: false)
        XCTAssertNil(role)
    }

    func testDeviceRoleAutoMigratesExistingChildDevice() {
        let suiteName = "app.familyphone.test.role.\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: suiteName)!
        defer { defaults.removePersistentDomain(forName: suiteName) }

        let role = DeviceRoleStore.currentRole(defaults: defaults, hasParentSession: false, hasChildDevice: true)
        XCTAssertEqual(role, .child)
    }

    // MARK: - Pairing Payload Parsing

    func testParsePairingPayloadJsonAndFallback() {
        let json = #"{"hosts":["https://familyphone.app"],"ticket":"AbCdEfGhIjKlMnOpQrSt1234"}"#
        let parsed = ChildSyncAPI.parsePairingPayload(json)
        XCTAssertEqual(parsed?.host, "https://familyphone.app")
        XCTAssertEqual(parsed?.ticket, "AbCdEfGhIjKlMnOpQrSt1234")

        let bare = ChildSyncAPI.parsePairingPayload("  ZyXwVuTsRqPoNmLkJiHg1234  ")
        XCTAssertEqual(bare?.host, "https://familyphone.app")
        XCTAssertEqual(bare?.ticket, "ZyXwVuTsRqPoNmLkJiHg1234")

        // Reject insecure http hosts by falling back to default HTTPS origin
        let httpJson = #"{"hosts":["http://insecure.example.com"],"ticket":"AbCdEfGhIjKlMnOpQrSt1234"}"#
        XCTAssertEqual(ChildSyncAPI.parsePairingPayload(httpJson)?.host, "https://familyphone.app")

        XCTAssertNil(ChildSyncAPI.parsePairingPayload("short"))
        XCTAssertNil(ChildSyncAPI.parsePairingPayload(""))
    }

    // MARK: - Offline PBKDF2-HMAC-SHA256 Parity with Python hosted/service.py

    func testRecoveryPinVerifierMatchesPythonPbkdf2() {
        // Matches: base64(hashlib.pbkdf2_hmac("sha256", b"4829", b"00112233445566778899aabbccddeeff", 1000, 32))
        let salt = "00112233445566778899aabbccddeeff"
        let candidateCode = "4829"
        let derived = RecoveryPinVerifier.deriveKeyBase64(candidateCode: candidateCode, salt: salt, iterations: 1000)
        XCTAssertNotNil(derived)
        XCTAssertTrue(RecoveryPinVerifier.verify(candidateCode: candidateCode, salt: salt, expectedBase64: derived!, iterations: 1000))
        XCTAssertFalse(RecoveryPinVerifier.verify(candidateCode: "0000", salt: salt, expectedBase64: derived!, iterations: 1000))
    }

    // MARK: - Policy Scheduler & Overnight Wraparound

    func testChildPolicySchedulerDaytimeAndOvernightWindows() {
        let tz = TimeZone(identifier: "UTC")!
        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = tz

        let policies = [
            SharedWeeklyPolicy(id: "everyday", name: "Everyday", color: "teal", isDefault: true, windows: []),
            SharedWeeklyPolicy(
                id: "school",
                name: "School Hours",
                color: "amber",
                isDefault: false,
                windows: [SharedWeeklyWindow(days: [1, 2, 3, 4, 5], start: "08:30", end: "15:15")]
            ),
            SharedWeeklyPolicy(
                id: "bedtime",
                name: "Bedtime",
                color: "slate",
                isDefault: false,
                windows: [SharedWeeklyWindow(days: [0, 1, 2, 3, 4], start: "21:30", end: "07:00")]
            ),
        ]

        // Monday 2027-01-04 09:00 UTC -> School Hours
        let monMorning = cal.date(from: DateComponents(year: 2027, month: 1, day: 4, hour: 9, minute: 0))!
        XCTAssertEqual(ChildPolicyScheduler.activePolicy(policies: policies, at: monMorning, timeZone: tz)?.id, "school")

        // Monday 2027-01-04 16:00 UTC -> Everyday
        let monAfternoon = cal.date(from: DateComponents(year: 2027, month: 1, day: 4, hour: 16, minute: 0))!
        XCTAssertEqual(ChildPolicyScheduler.activePolicy(policies: policies, at: monAfternoon, timeZone: tz)?.id, "everyday")

        // Tuesday 2027-01-05 02:00 UTC -> Monday overnight Bedtime
        let tueEarly = cal.date(from: DateComponents(year: 2027, month: 1, day: 5, hour: 2, minute: 0))!
        XCTAssertEqual(ChildPolicyScheduler.activePolicy(policies: policies, at: tueEarly, timeZone: tz)?.id, "bedtime")

        // Next transition after Monday 09:00 -> Monday 15:15
        let next = ChildPolicyScheduler.nextTransitionDate(policies: policies, after: monMorning, timeZone: tz)
        let expected = cal.date(from: DateComponents(year: 2027, month: 1, day: 4, hour: 15, minute: 15))!
        XCTAssertEqual(next, expected)

        // Schedule specs deduplicate and cap <= 18
        let specs = ChildPolicyScheduler.buildScheduleSpecs(policies: policies)
        XCTAssertEqual(specs.count, 2)
        XCTAssertEqual(specs[0].activityName, "fp_0830_1515")
        XCTAssertEqual(specs[1].activityName, "fp_2130_0700")
    }

    // MARK: - Offline Location Buffer

    func testChildLocationBufferSpacingAndPruning() {
        let tempURL = FileManager.default.temporaryDirectory.appendingPathComponent("fp_loc_test_\(UUID().uuidString).json")
        defer { try? FileManager.default.removeItem(at: tempURL) }

        let buf = ChildLocationBuffer(fileURL: tempURL)
        let s1 = ChildLocationSample(at: 1000, lat: 47.66, lon: -122.34, acc: 10, speed: 0.5, battery: 90)
        let sTooClose = ChildLocationSample(at: 1010, lat: 47.66, lon: -122.34, acc: 10, speed: 0.5, battery: 90)
        let sForced = ChildLocationSample(at: 1015, lat: 47.661, lon: -122.341, acc: 8, speed: 0.0, battery: 89)
        let sLater = ChildLocationSample(at: 1100, lat: 47.662, lon: -122.342, acc: 12, speed: 1.2, battery: 88)

        XCTAssertTrue(buf.append(s1))
        XCTAssertFalse(buf.append(sTooClose))
        XCTAssertTrue(buf.append(sForced, force: true))
        XCTAssertTrue(buf.append(sLater))
        XCTAssertEqual(buf.count, 3)

        buf.prune(upToAckedAt: 1015)
        XCTAssertEqual(buf.count, 1)
        XCTAssertEqual(buf.batch().first?.at, 1100)
    }

    // MARK: - Sync Reply & Parent Mode iOS Summary Parsing

    func testParseSyncReplyAndIosPhoneSummaryPill() {
        let raw: [String: Any] = [
            "childName": "Sam",
            "planOwner": "Parent One",
            "timeFormat": "12h",
            "policy": ["revision": 7, "dns": "family.cloudflare-dns.com", "onlineMinutes": 20],
            "weeklyPolicies": [
                ["id": "everyday", "name": "Everyday", "color": "teal", "isDefault": true, "windows": []]
            ],
            "deviceCommands": [
                ["id": "cmd-1", "kind": "locate_now", "expiresAt": 1_900_000_000]
            ],
            "ackedLocationAt": 1_750_000_000,
            "ackedAuditIds": ["evt-1"],
        ]
        let reply = ChildSyncAPI.parseSyncReply(raw)
        XCTAssertEqual(reply.childName, "Sam")
        XCTAssertEqual(reply.revision, 7)
        XCTAssertEqual(reply.dnsHost, "family.cloudflare-dns.com")
        XCTAssertEqual(reply.onlineMinutes, 20)
        XCTAssertEqual(reply.deviceCommands.count, 1)
        XCTAssertEqual(reply.deviceCommands.first?.kind, "locate_now")
        XCTAssertEqual(reply.ackedLocationAt, 1_750_000_000)

        let state = FamilyPhoneHelpers.parseHouseholdState([
            "user": "parent_one",
            "role": "owner",
            "available": true,
            "children": ["Sam": ["profile": "Older Kids"]],
            "phones": [
                "dev-ios": [
                    "child": "Sam",
                    "confirmed": true,
                    "platform": "ios",
                    "status": "Screen Time protected",
                    "screenTimeAuth": "approved",
                    "model": "",
                    "network": "matched",
                    "locationAccess": "background",
                ]
            ],
        ])
        XCTAssertEqual(state.childProtectionPill(for: "Sam").text, "Protected")
        XCTAssertEqual(state.friendlyDeviceLabel("dev-ios"), "Sam's iPhone")
        XCTAssertEqual(state.phones.first?.platform, "ios")
    }

    // MARK: - Multi-Parent Unlock PIN Matching

    func testMultiParentPinMatchAndSyncParsing() {
        let saltA = "11112222333344445555666677778888"
        let saltB = "aaaabbbbccccddddeeeeffff00001111"
        let vA = RecoveryPinVerifier.deriveKeyBase64(candidateCode: "1357", salt: saltA, iterations: 1000)!
        let vB = RecoveryPinVerifier.deriveKeyBase64(candidateCode: "2468", salt: saltB, iterations: 1000)!

        let reply = ChildSyncAPI.parseSyncReply([
            "parentPins": [
                ["parent": "parent_a", "salt": saltA, "verifier": vA, "isPassword": false, "updatedAt": 100],
                ["parent": "parent_b", "salt": saltB, "verifier": vB, "isPassword": false, "updatedAt": 200],
            ],
        ])
        let creds = reply.parentPins ?? []
        XCTAssertEqual(creds.count, 2)
        XCTAssertEqual(RecoveryPinVerifier.matchParent(candidateCode: "1357", credentials: creds, iterations: 1000), "parent_a")
        XCTAssertEqual(RecoveryPinVerifier.matchParent(candidateCode: "2468", credentials: creds, iterations: 1000), "parent_b")
        XCTAssertNil(RecoveryPinVerifier.matchParent(candidateCode: "9999", credentials: creds, iterations: 1000))

        // Empty array in reply is preserved (not nil) so revoking all PINs clears local cache
        let emptyReply = ChildSyncAPI.parseSyncReply(["parentPins": []])
        XCTAssertEqual(emptyReply.parentPins, [])
    }
}
