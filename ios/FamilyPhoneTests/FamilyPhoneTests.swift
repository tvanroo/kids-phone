import XCTest
@testable import FamilyPhone

final class FamilyPhoneTests: XCTestCase {

    // MARK: - parseHouseholdState

    func testParseHouseholdStateSignedOut() {
        let state = FamilyPhoneHelpers.parseHouseholdState(["signedOut": true])
        XCTAssertTrue(state.signedOut)
        XCTAssertEqual(state.user, "")
        XCTAssertTrue(state.children.isEmpty)
        XCTAssertTrue(state.phones.isEmpty)
        XCTAssertFalse(state.canEdit)
        XCTAssertFalse(state.isOwner)
        XCTAssertNil(state.plan)
    }

    func testParseHouseholdStateFullPayload() {
        let raw: [String: Any] = [
            "user": "parent_one",
            "role": "owner",
            "accountEmail": "parent@example.com",
            "accountPhone": "555-0101",
            "timezone": "America/Los_Angeles",
            "timeFormat": "24h",
            "revision": 42,
            "available": true,
            "planKind": "paid",
            "planEnd": 1_800_000_000,
            "planOwner": "parent_one",
            "planSource": "stripe",
            "plan": [
                "id": "plan-annual-1",
                "interval": "annual",
                "renew": true,
            ],
            "profiles": ["Young Kids", "Older Kids", "Teens"],
            "children": [
                "Maya": ["profile": "Older Kids"],
                "Leo": ["profile": "Young Kids"],
            ],
            "familyCards": [
                "child:Maya": [
                    "number": "555-0102",
                    "email": "maya@example.com",
                    "address": "100 Main St",
                ],
            ],
            "rules": [
                "Maya": [
                    "dns": "clean.example.net",
                    "vpn": "required",
                    "playStoreMode": "quarantine",
                ],
            ],
            "phones": [
                "dev-1": [
                    "child": "Maya",
                    "confirmed": true,
                    "status": "Locked kiosk",
                    "model": "Pixel 8a",
                    "last": 1_750_000_000,
                    "network": "matched",
                    "isOwner": true,
                    "inParentMode": false,
                    "managedKiosk": true,
                    "lockInterrupted": false,
                    "hasPin": true,
                    "pinKind": "pin",
                    "activePolicy": "school",
                    "pendingActions": ["sync"],
                    "installedApps": [
                        "com.google.android.dialer": "Phone",
                        "com.google.android.apps.messaging": "Messages",
                    ],
                    "quarantinedApps": [:],
                    "locationAccess": "granted",
                ],
            ],
            "weeklyPolicies": [
                "Maya": [
                    [
                        "id": "everyday",
                        "name": "Everyday",
                        "color": "teal",
                        "isDefault": true,
                        "apps": ["com.google.android.dialer"],
                        "windows": [],
                    ],
                    [
                        "id": "school",
                        "name": "School Hours",
                        "color": "blue",
                        "isDefault": false,
                        "apps": ["com.google.android.dialer"],
                        "windows": [
                            ["days": [1, 2, 3, 4, 5], "start": "08:00", "end": "15:00"],
                        ],
                    ],
                ],
            ],
            "schoolZones": [
                "Maya": [
                    "enabled": true,
                    "label": "Oak Ridge Elementary",
                    "lat": 37.3318,
                    "lon": -122.0312,
                    "radiusMeters": 50,   // clamped to 100
                    "graceMinutes": 120,  // clamped to 60
                ],
            ],
            "schoolAlerts": [
                [
                    "id": "alert-old",
                    "child": "Maya",
                    "device": "dev-1",
                    "state": "dismissed",
                    "schoolLabel": "Oak Ridge Elementary",
                    "triggeredAt": 1_749_999_000,
                    "lat": 37.3350,
                    "lon": -122.0350,
                    "distanceMeters": 480,
                    "dismissedBy": "parent_one",
                ],
                [
                    "id": "alert-new",
                    "child": "Maya",
                    "device": "dev-1",
                    "state": "active",
                    "schoolLabel": "Oak Ridge Elementary",
                    "triggeredAt": 1_750_000_100,
                    "lat": 37.3360,
                    "lon": -122.0360,
                    "distanceMeters": 620,
                ],
            ],
            "unlocks": [
                "unl-1": [
                    "child": "Maya",
                    "device": "dev-1",
                    "until": 1_750_000_900,
                    "minutes": 15,
                ],
            ],
            "pendingRequests": [
                "req-active": [
                    "child": "Maya",
                    "device": "dev-1",
                    "kind": "app",
                    "state": "pending",
                    "until": 1_750_000_500,
                    "revision": 42,
                    "package": "com.example.maps",
                    "label": "Maps",
                ],
                "req-approved": [
                    "child": "Maya",
                    "device": "dev-1",
                    "kind": "time",
                    "state": "approved",
                    "until": 1_750_000_100,
                ],
            ],
            "latestLocations": [
                "Maya": [
                    "device": "dev-1",
                    "model": "Pixel 8a",
                    "at": 1_750_000_050,
                    "lat": 37.3320,
                    "lon": -122.0310,
                    "acc": 12,
                    "speed": 0.5,
                    "battery": 84,
                ],
                "Ghost": [
                    "device": "dev-9",
                    "at": 0,
                    "lat": 37.0,
                    "lon": -122.0,
                ],
            ],
            "members": [
                ["parent_one", "owner", 0],
            ],
        ]

        let state = FamilyPhoneHelpers.parseHouseholdState(raw)
        XCTAssertFalse(state.signedOut)
        XCTAssertEqual(state.user, "parent_one")
        XCTAssertEqual(state.role, "owner")
        XCTAssertTrue(state.isOwner)
        XCTAssertTrue(state.canEdit)
        XCTAssertTrue(state.is24h)
        XCTAssertEqual(state.revision, 42)
        XCTAssertEqual(state.accountEmail, "parent@example.com")

        // Plan
        XCTAssertEqual(state.plan?.id, "plan-annual-1")
        XCTAssertEqual(state.plan?.kind, "paid")
        XCTAssertEqual(state.plan?.interval, "annual")
        XCTAssertEqual(state.plan?.renew, true)
        XCTAssertEqual(state.plan?.available, true)

        // Children sorted alphabetically
        XCTAssertEqual(state.children.map(\.name), ["Leo", "Maya"])
        let maya = state.children.first(where: { $0.name == "Maya" })
        XCTAssertEqual(maya?.phoneNumber, "555-0102")
        XCTAssertEqual(maya?.email, "maya@example.com")
        XCTAssertEqual(maya?.dns, "clean.example.net")

        // Phones + protection pills
        XCTAssertEqual(state.phones.count, 1)
        XCTAssertEqual(state.phones.first?.id, "dev-1")
        XCTAssertEqual(state.childProtectionPill(for: "Maya").text, "Protected")
        XCTAssertEqual(state.childProtectionPill(for: "Leo").text, "Pair Phone")
        XCTAssertEqual(state.friendlyDeviceLabel("dev-1"), "Maya's Pixel 8a")

        // Weekly policies
        XCTAssertEqual(state.weeklyPolicies["Maya"]?.count, 2)

        // School zones clamped
        XCTAssertEqual(state.schoolZones["Maya"]?.enabled, true)
        XCTAssertEqual(state.schoolZones["Maya"]?.radiusMeters, 100)
        XCTAssertEqual(state.schoolZones["Maya"]?.graceMinutes, 60)

        // School alerts sorted newest first + activeSchoolAlerts filter
        XCTAssertEqual(state.schoolAlerts.map(\.id), ["alert-new", "alert-old"])
        XCTAssertEqual(state.activeSchoolAlerts.map(\.id), ["alert-new"])

        // Pending requests merge unlocks + pending only, sorted by until ascending
        XCTAssertEqual(state.pendingRequests.map(\.id), ["req-active", "unl-1"])
        XCTAssertEqual(state.pendingRequests.first?.kind, "app")
        XCTAssertEqual(state.pendingRequests.last?.kind, "unlock")

        // Locations skip zero timestamp
        XCTAssertEqual(state.latestLocations.count, 1)
        XCTAssertEqual(state.latestLocations["Maya"]?.battery, 84)
        XCTAssertNil(state.latestLocations["Ghost"])
    }

    // MARK: - School Alert Formatting & Diffing

    func testFormatSchoolAlertTitleAndSubtitle() {
        let named = SchoolAlert(
            id: "a1",
            child: "Maya",
            device: "dev-1",
            state: "active",
            schoolLabel: "Oak Ridge",
            triggeredAt: 1_750_000_000,
            returnedAt: nil,
            lat: 37.33,
            lon: -122.03,
            distanceMeters: 150,
            dismissedBy: ""
        )
        XCTAssertEqual(FamilyPhoneHelpers.formatSchoolAlertTitle(named), "Maya is away from Oak Ridge")
        XCTAssertEqual(
            FamilyPhoneHelpers.formatSchoolAlertSubtitle(named),
            "Outside School Hours zone · 150 m away"
        )

        let unnamed = SchoolAlert(
            id: "a2",
            child: "Leo",
            device: "dev-2",
            state: "active",
            schoolLabel: "",
            triggeredAt: 1_750_000_000,
            returnedAt: nil,
            lat: 37.33,
            lon: -122.03,
            distanceMeters: 1609,
            dismissedBy: ""
        )
        XCTAssertEqual(FamilyPhoneHelpers.formatSchoolAlertTitle(unnamed), "Leo is away from School")
        XCTAssertEqual(
            FamilyPhoneHelpers.formatSchoolAlertSubtitle(unnamed),
            "Outside School Hours zone · 1.0 mi away"
        )
    }

    func testFormatDistanceAway() {
        XCTAssertEqual(FamilyPhoneHelpers.formatDistanceAway(-25), "0 m away")
        XCTAssertEqual(FamilyPhoneHelpers.formatDistanceAway(0), "0 m away")
        XCTAssertEqual(FamilyPhoneHelpers.formatDistanceAway(199), "199 m away")
        XCTAssertEqual(FamilyPhoneHelpers.formatDistanceAway(200), "0.1 mi away")
        XCTAssertEqual(FamilyPhoneHelpers.formatDistanceAway(1609), "1.0 mi away")
        XCTAssertEqual(FamilyPhoneHelpers.formatDistanceAway(3219), "2.0 mi away")
    }

    func testDiffNewIds() {
        let diff = FamilyPhoneHelpers.diffNewIds(current: ["a", "b", "c"], previous: ["b", "d"])
        XCTAssertEqual(diff, ["a", "c"])
        XCTAssertTrue(FamilyPhoneHelpers.diffNewIds(current: ["a"], previous: ["a", "b"]).isEmpty)
    }

    // MARK: - Weekly Policy Resolution

    func testActivePolicyAtWeekdayOvernightAndFallback() {
        let everyday = WeeklyPolicy(
            id: "everyday",
            name: "Everyday",
            color: "teal",
            isDefault: true,
            apps: [],
            windows: []
        )
        let school = WeeklyPolicy(
            id: "school",
            name: "School Hours",
            color: "blue",
            isDefault: false,
            apps: [],
            windows: [WeeklyWindow(days: [1, 2, 3, 4, 5], start: "08:00", end: "15:00")]
        )
        let bedtime = WeeklyPolicy(
            id: "bedtime",
            name: "Bedtime",
            color: "purple",
            isDefault: false,
            apps: [],
            windows: [WeeklyWindow(days: [0, 1, 2, 3, 4], start: "21:00", end: "07:00")]
        )
        let list = [everyday, school, bedtime]

        // Empty list -> nil
        XCTAssertNil(FamilyPhoneHelpers.activePolicyAt(policies: [], day: 1, hour: 10))
        // Monday 10:30 -> School Hours
        XCTAssertEqual(FamilyPhoneHelpers.activePolicyAt(policies: list, day: 1, hour: 10)?.id, "school")
        // Monday 16:30 -> Everyday fallback
        XCTAssertEqual(FamilyPhoneHelpers.activePolicyAt(policies: list, day: 1, hour: 16)?.id, "everyday")
        // Sunday 22:30 -> Bedtime (same day start)
        XCTAssertEqual(FamilyPhoneHelpers.activePolicyAt(policies: list, day: 0, hour: 22)?.id, "bedtime")
        // Monday 06:30 -> Bedtime (wrapped from Sunday night)
        XCTAssertEqual(FamilyPhoneHelpers.activePolicyAt(policies: list, day: 1, hour: 6)?.id, "bedtime")
        // Saturday 06:30 -> Everyday (Friday night is not in Bedtime days)
        XCTAssertEqual(FamilyPhoneHelpers.activePolicyAt(policies: list, day: 6, hour: 6)?.id, "everyday")
    }

    // MARK: - App Deduplication, Pruning & Disambiguation

    func testBuildPolicyEditorItemsPrePairingOemDedup() {
        let result = FamilyPhoneHelpers.buildPolicyEditorItems(
            installedMap: [:],
            catalog: [:],
            existingApps: [
                "com.google.android.dialer",
                "com.samsung.android.dialer",
                "com.android.vending", // blocked store must be dropped
            ]
        )
        let phoneTiles = result.items.filter { $0.label == "Phone" }
        XCTAssertEqual(phoneTiles.count, 1)
        XCTAssertTrue(result.selected.contains("com.google.android.dialer"))
        XCTAssertTrue(result.selected.contains("com.samsung.android.dialer"))
        XCTAssertTrue(result.selected.contains("com.android.dialer"))
        XCTAssertFalse(result.selected.contains("com.android.vending"))
        XCTAssertFalse(result.items.contains(where: { $0.pkg == "com.android.vending" }))
    }

    func testBuildPolicyEditorItemsAndVisibleAppsPruneGhostAfterPairing() {
        let installed = [
            "com.google.android.dialer": "Phone",
            "com.google.android.apps.messaging": "Messages",
            "com.android.vending": "Play Store",
        ]
        let existing = [
            "com.google.android.dialer",
            "com.example.stale.removed.app",
            "com.android.vending",
        ]
        let editor = FamilyPhoneHelpers.buildPolicyEditorItems(
            installedMap: installed,
            catalog: ["com.example.stale.removed.app": "Old Ghost"],
            existingApps: existing
        )
        XCTAssertFalse(editor.items.contains(where: { $0.pkg == "com.example.stale.removed.app" }))
        XCTAssertFalse(editor.items.contains(where: { $0.pkg == "com.android.vending" }))
        XCTAssertEqual(editor.selected, ["com.google.android.dialer"])

        let visible = FamilyPhoneHelpers.resolveVisiblePolicyApps(
            installedMap: installed,
            catalog: ["com.example.stale.removed.app": "Old Ghost"],
            rawPkgs: existing
        )
        XCTAssertEqual(visible.count, 1)
        XCTAssertEqual(visible.first?.pkg, "com.google.android.dialer")
        XCTAssertEqual(visible.first?.label, "Phone")
    }

    func testDisambiguateTwoInstalledMessagesApps() {
        let installed = [
            "com.google.android.apps.messaging": "Messages",
            "com.samsung.android.messaging": "Messages",
            "com.google.android.dialer": "Phone",
        ]
        let visible = FamilyPhoneHelpers.resolveVisiblePolicyApps(
            installedMap: installed,
            catalog: [:],
            rawPkgs: Array(installed.keys)
        )
        let labelsByPkg = Dictionary(uniqueKeysWithValues: visible.map { ($0.pkg, $0.label) })
        XCTAssertEqual(labelsByPkg["com.google.android.apps.messaging"], "Messages (Google)")
        XCTAssertEqual(labelsByPkg["com.samsung.android.messaging"], "Messages (Samsung)")
        XCTAssertEqual(labelsByPkg["com.google.android.dialer"], "Phone")

        let editor = FamilyPhoneHelpers.buildPolicyEditorItems(
            installedMap: installed,
            catalog: [:],
            existingApps: Array(installed.keys)
        )
        let editorLabels = Dictionary(uniqueKeysWithValues: editor.items.map { ($0.pkg, $0.label) })
        XCTAssertEqual(editorLabels["com.google.android.apps.messaging"], "Messages (Google)")
        XCTAssertEqual(editorLabels["com.samsung.android.messaging"], "Messages (Samsung)")
    }

    // MARK: - Formatting Helpers

    func testFormatClock12hAnd24h() {
        XCTAssertEqual(FamilyPhoneHelpers.formatClock("00:05", is24h: false), "12:05 AM")
        XCTAssertEqual(FamilyPhoneHelpers.formatClock("08:30", is24h: false), "8:30 AM")
        XCTAssertEqual(FamilyPhoneHelpers.formatClock("12:00", is24h: false), "12:00 PM")
        XCTAssertEqual(FamilyPhoneHelpers.formatClock("15:45", is24h: false), "3:45 PM")
        XCTAssertEqual(FamilyPhoneHelpers.formatClock("08:30", is24h: true), "08:30")
        XCTAssertEqual(FamilyPhoneHelpers.formatClock("21:15", is24h: true), "21:15")
    }

    func testFormatDays() {
        XCTAssertEqual(FamilyPhoneHelpers.formatDays([5, 3, 1, 4, 2]), "Mon–Fri")
        XCTAssertEqual(FamilyPhoneHelpers.formatDays([6, 0]), "Sat–Sun")
        XCTAssertEqual(FamilyPhoneHelpers.formatDays([0, 1, 2, 3, 4]), "Sun–Thu")
        XCTAssertEqual(FamilyPhoneHelpers.formatDays([5, 6]), "Fri–Sat")
        XCTAssertEqual(FamilyPhoneHelpers.formatDays([0, 1, 2, 3, 4, 5, 6]), "Every day")
        XCTAssertEqual(FamilyPhoneHelpers.formatDays([3, 1, 1]), "Mon, Wed")
    }

    func testFormatApiError() {
        XCTAssertEqual(
            FamilyPhoneHelpers.formatApiError(op: "login", code: 429),
            "Too many attempts. Please wait 5 minutes and try again."
        )
        XCTAssertEqual(
            FamilyPhoneHelpers.formatApiError(op: "state", code: 403),
            "Access denied or session expired. Please sign in again."
        )
        XCTAssertTrue(
            FamilyPhoneHelpers.formatApiError(op: "login", code: 400).contains("Forgot passphrase")
        )
        XCTAssertTrue(
            FamilyPhoneHelpers.formatApiError(op: "register", code: 400).contains("already registered")
        )
        XCTAssertTrue(
            FamilyPhoneHelpers.formatApiError(op: "requestRecovery", code: 400).contains("reset link")
        )
        XCTAssertEqual(
            FamilyPhoneHelpers.formatApiError(op: "sync", code: 502),
            "Could not complete request (HTTP 502). Please try again."
        )
    }

    func testFormatPlanHeadline() {
        XCTAssertEqual(FamilyPhoneHelpers.formatPlanHeadline(nil), "No active plan")

        let ended = PlanInfo(
            id: "p0",
            kind: "paid",
            interval: "annual",
            end: 1_800_000_000,
            renew: false,
            available: false,
            ownerDisplay: "parent_one",
            source: "stripe"
        )
        XCTAssertEqual(FamilyPhoneHelpers.formatPlanHeadline(ended), "Plan ended · cloud management paused")

        let trial = PlanInfo(
            id: "p1",
            kind: "trial",
            interval: "annual",
            end: 1_800_000_000,
            renew: false,
            available: true,
            ownerDisplay: "parent_one",
            source: "trial"
        )
        XCTAssertTrue(FamilyPhoneHelpers.formatPlanHeadline(trial).hasPrefix("14-day free trial · ends "))

        let monthlyRenew = PlanInfo(
            id: "p2",
            kind: "paid",
            interval: "monthly",
            end: 1_800_000_000,
            renew: true,
            available: true,
            ownerDisplay: "parent_one",
            source: "stripe"
        )
        XCTAssertTrue(FamilyPhoneHelpers.formatPlanHeadline(monthlyRenew).hasPrefix("Monthly plan · renews "))

        let monthlyEnd = PlanInfo(
            id: "p3",
            kind: "paid",
            interval: "monthly",
            end: 1_800_000_000,
            renew: false,
            available: true,
            ownerDisplay: "parent_one",
            source: "stripe"
        )
        XCTAssertTrue(FamilyPhoneHelpers.formatPlanHeadline(monthlyEnd).hasPrefix("Monthly plan · ends "))

        let annualRenew = PlanInfo(
            id: "p4",
            kind: "paid",
            interval: "annual",
            end: 1_800_000_000,
            renew: true,
            available: true,
            ownerDisplay: "parent_one",
            source: "stripe"
        )
        XCTAssertTrue(FamilyPhoneHelpers.formatPlanHeadline(annualRenew).hasPrefix("Annual plan · renews "))

        let annualEnd = PlanInfo(
            id: "p5",
            kind: "paid",
            interval: "annual",
            end: 1_800_000_000,
            renew: false,
            available: true,
            ownerDisplay: "parent_one",
            source: "stripe"
        )
        XCTAssertTrue(FamilyPhoneHelpers.formatPlanHeadline(annualEnd).hasPrefix("Annual plan · ends "))
    }

    // MARK: - Adaptive Dark / Light Theme

    func testFamilyThemeAdaptiveColorsDifferInLightAndDark() {
        let lightTraits = UITraitCollection(userInterfaceStyle: .light)
        let darkTraits = UITraitCollection(userInterfaceStyle: .dark)

        let pairs: [(String, UIColor)] = [
            ("background", UIColor(FamilyTheme.background)),
            ("surface", UIColor(FamilyTheme.surface)),
            ("ink", UIColor(FamilyTheme.ink)),
            ("primary", UIColor(FamilyTheme.primary)),
            ("primaryFill", UIColor(FamilyTheme.primaryFill)),
        ]

        for (name, color) in pairs {
            let lightResolved = color.resolvedColor(with: lightTraits)
            let darkResolved = color.resolvedColor(with: darkTraits)
            var lr: CGFloat = 0, lg: CGFloat = 0, lb: CGFloat = 0, la: CGFloat = 0
            var dr: CGFloat = 0, dg: CGFloat = 0, db: CGFloat = 0, da: CGFloat = 0
            XCTAssertTrue(lightResolved.getRed(&lr, green: &lg, blue: &lb, alpha: &la), "\(name) light RGBA")
            XCTAssertTrue(darkResolved.getRed(&dr, green: &dg, blue: &db, alpha: &da), "\(name) dark RGBA")
            let differs = abs(lr - dr) > 0.01 || abs(lg - dg) > 0.01 || abs(lb - db) > 0.01
            XCTAssertTrue(differs, "FamilyTheme.\(name) must resolve to distinct Light and Dark colors")
        }
    }

    func testFormatPendingAction() {
        XCTAssertEqual(
            FamilyPhoneHelpers.formatPendingAction("unlock_parent_mode"),
            "Unlocking Parent Mode (waiting for phone check-in)"
        )
        XCTAssertEqual(
            FamilyPhoneHelpers.formatPendingAction("lock_kids_mode"),
            "Locking into Kids Mode (waiting for phone check-in)"
        )
        XCTAssertEqual(
            FamilyPhoneHelpers.formatPendingAction("locate_now"),
            "Requesting live GPS check-in"
        )
        XCTAssertEqual(
            FamilyPhoneHelpers.formatPendingAction("sync"),
            "Syncing household rules"
        )
        XCTAssertEqual(
            FamilyPhoneHelpers.formatPendingAction("custom_action"),
            "Custom action"
        )
    }

    func testVisibleScheduleRowsCompactAndExpanded() {
        let everyday = WeeklyPolicy(id: "everyday", name: "Everyday", color: "teal", isDefault: true, apps: [], windows: [])
        let school = WeeklyPolicy(
            id: "school",
            name: "School Hours",
            color: "amber",
            isDefault: false,
            apps: [],
            windows: [WeeklyWindow(days: [1, 2, 3, 4, 5], start: "09:00", end: "15:50")]
        )
        let standardBed = WeeklyPolicy(
            id: "bedtime",
            name: "Bedtime",
            color: "slate",
            isDefault: false,
            apps: [],
            windows: [
                WeeklyWindow(days: [0, 1, 2, 3, 4], start: "20:30", end: "07:00"),
                WeeklyWindow(days: [5, 6], start: "21:30", end: "08:00"),
            ]
        )

        // Standard 7a-10p stays compact
        let compact = FamilyPhoneHelpers.visibleScheduleRows(policies: [everyday, school, standardBed], showAll24Hours: false)
        XCTAssertEqual(compact.first, ScheduleGridRow(hour: 7, dayOffset: 0))
        XCTAssertEqual(compact.last, ScheduleGridRow(hour: 22, dayOffset: 0))
        XCTAssertEqual(compact.count, 16)

        // 11 PM weekend bedtime expands to 23
        let lateBed = WeeklyPolicy(
            id: "bedtime",
            name: "Bedtime",
            color: "slate",
            isDefault: false,
            apps: [],
            windows: [
                WeeklyWindow(days: [0, 1, 2, 3, 4], start: "21:00", end: "07:00"),
                WeeklyWindow(days: [5, 6], start: "23:00", end: "08:00"),
            ]
        )
        let lateRows = FamilyPhoneHelpers.visibleScheduleRows(policies: [everyday, school, lateBed], showAll24Hours: false)
        XCTAssertEqual(lateRows.first, ScheduleGridRow(hour: 7, dayOffset: 0))
        XCTAssertEqual(lateRows.last, ScheduleGridRow(hour: 23, dayOffset: 0))

        // 1 AM weekend bedtime expands past midnight (dayOffset: 1)
        let midnightBed = WeeklyPolicy(
            id: "bedtime",
            name: "Bedtime",
            color: "slate",
            isDefault: false,
            apps: [],
            windows: [
                WeeklyWindow(days: [0, 1, 2, 3, 4], start: "22:00", end: "06:00"),
                WeeklyWindow(days: [6, 0], start: "01:00", end: "09:00"),
            ]
        )
        let midRows = FamilyPhoneHelpers.visibleScheduleRows(policies: [everyday, school, midnightBed], showAll24Hours: false)
        XCTAssertEqual(midRows.first, ScheduleGridRow(hour: 6, dayOffset: 0))
        XCTAssertTrue(midRows.contains(ScheduleGridRow(hour: 23, dayOffset: 0)))
        XCTAssertTrue(midRows.contains(ScheduleGridRow(hour: 0, dayOffset: 1)))
        XCTAssertTrue(midRows.contains(ScheduleGridRow(hour: 1, dayOffset: 1)))

        // Full 24h mode always returns 0...23
        let all24 = FamilyPhoneHelpers.visibleScheduleRows(policies: [everyday, school, standardBed], showAll24Hours: true)
        XCTAssertEqual(all24.map(\.hour), Array(0...23))
        XCTAssertTrue(all24.allSatisfy { $0.dayOffset == 0 })
    }
}
