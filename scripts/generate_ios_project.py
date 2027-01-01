#!/usr/bin/env python3
"""Deterministically generate ios/FamilyPhone.xcodeproj and shared FamilyPhone.xcscheme.

Zero external dependencies (no xcodegen required). Scans all .swift files under
ios/FamilyPhone/, ios/Shared/, ios/Extensions/*/, and ios/FamilyPhoneTests/ and
derives stable 24-hex-char uppercase PBX UUIDs from SHA-256 of logical paths so
repeated runs are byte-for-byte identical.
"""
from __future__ import annotations

import hashlib
import json
import re
from pathlib import Path

APP_TARGET_NAME = "FamilyPhone"
TEST_TARGET_NAME = "FamilyPhoneTests"
SHARED_DIR_NAME = "Shared"
EXTENSIONS_DIR_NAME = "Extensions"

APP_BUNDLE_ID = "app.familyphone"
TEST_BUNDLE_ID = "app.familyphone.tests"
TEAM_ID = "J997PDPCC4"
MARKETING_VERSION = "1.1"
CURRENT_PROJECT_VERSION = "1"
DEPLOYMENT_TARGET = "17.0"
SWIFT_VERSION = "5.0"

EXTENSIONS: list[dict[str, str]] = [
    {
        "dir": "DeviceActivityMonitor",
        "target": "DeviceActivityMonitorExtension",
        "bundle_id": "app.familyphone.DeviceActivityMonitor",
        "entitlements": "DeviceActivityMonitor.entitlements",
    },
    {
        "dir": "ShieldConfiguration",
        "target": "ShieldConfigurationExtension",
        "bundle_id": "app.familyphone.ShieldConfiguration",
        "entitlements": "ShieldConfiguration.entitlements",
    },
    {
        "dir": "ShieldAction",
        "target": "ShieldActionExtension",
        "bundle_id": "app.familyphone.ShieldAction",
        "entitlements": "ShieldAction.entitlements",
    },
]

_SAFE_TOKEN_RE = re.compile(r"^[A-Za-z0-9_./]+$")


def pbx_id(logical_key: str) -> str:
    return hashlib.sha256(f"familyphone-ios:{logical_key}".encode("utf-8")).hexdigest()[:24].upper()


def q(value: str) -> str:
    if _SAFE_TOKEN_RE.match(value):
        return value
    escaped = value.replace("\\", "\\\\").replace('"', '\\"')
    return f'"{escaped}"'


def _build_group_tree(root_dir: Path, base_rel: str, file_refs: dict[str, str], comments: dict[str, str]):
    """Recursively construct PBXGroup entries mirroring directories under root_dir."""
    groups: list[tuple[str, str, list[str], str]] = []

    def walk(current: Path, rel_from_ios: str) -> str:
        gid = pbx_id(f"group:{rel_from_ios}")
        name = current.name
        comments[gid] = name
        children: list[str] = []

        subdirs = sorted(
            [p for p in current.iterdir() if p.is_dir() and not p.name.endswith(".xcassets") and not p.name.startswith(".")],
            key=lambda p: p.name.lower(),
        )
        for sd in subdirs:
            children.append(walk(sd, f"{rel_from_ios}/{sd.name}"))

        files = sorted(
            [
                p
                for p in current.iterdir()
                if (p.is_file() and (p.suffix in (".swift", ".entitlements") or p.name == "Info.plist"))
                or (p.is_dir() and p.name.endswith(".xcassets"))
            ],
            key=lambda p: p.name.lower(),
        )
        for f in files:
            f_rel = f"{rel_from_ios}/{f.name}"
            if f_rel in file_refs:
                children.append(file_refs[f_rel])

        groups.append((gid, name, children, name))
        return gid

    root_gid = walk(root_dir, base_rel)
    return root_gid, groups


def generate_project(ios_dir: Path) -> dict:
    app_dir = ios_dir / APP_TARGET_NAME
    shared_dir = ios_dir / SHARED_DIR_NAME
    extensions_root = ios_dir / EXTENSIONS_DIR_NAME
    test_dir = ios_dir / TEST_TARGET_NAME
    xcodeproj_dir = ios_dir / f"{APP_TARGET_NAME}.xcodeproj"
    schemes_dir = xcodeproj_dir / "xcshareddata" / "xcschemes"
    schemes_dir.mkdir(parents=True, exist_ok=True)

    app_swift = sorted(p.relative_to(ios_dir).as_posix() for p in app_dir.rglob("*.swift") if p.is_file())
    shared_swift = sorted(p.relative_to(ios_dir).as_posix() for p in shared_dir.rglob("*.swift") if p.is_file()) if shared_dir.is_dir() else []
    test_swift = sorted(p.relative_to(ios_dir).as_posix() for p in test_dir.rglob("*.swift") if p.is_file()) if test_dir.is_dir() else []

    active_extensions: list[dict] = []
    for spec in EXTENSIONS:
        ext_dir = extensions_root / spec["dir"]
        if not ext_dir.is_dir():
            continue
        ext_swift = sorted(p.relative_to(ios_dir).as_posix() for p in ext_dir.rglob("*.swift") if p.is_file())
        info_rel = f"{EXTENSIONS_DIR_NAME}/{spec['dir']}/Info.plist"
        ent_rel = f"{EXTENSIONS_DIR_NAME}/{spec['dir']}/{spec['entitlements']}"
        active_extensions.append({
            **spec,
            "path": ext_dir,
            "rel_dir": f"{EXTENSIONS_DIR_NAME}/{spec['dir']}",
            "swift": ext_swift,
            "info_rel": info_rel if (ios_dir / info_rel).is_file() else None,
            "ent_rel": ent_rel if (ios_dir / ent_rel).is_file() else None,
        })

    info_plist_rel = f"{APP_TARGET_NAME}/Info.plist"
    entitlements_rel = f"{APP_TARGET_NAME}/{APP_TARGET_NAME}.entitlements"
    assets_rel = f"{APP_TARGET_NAME}/Assets.xcassets"
    has_info_plist = (ios_dir / info_plist_rel).is_file()
    has_entitlements = (ios_dir / entitlements_rel).is_file()
    has_assets = (ios_dir / assets_rel).is_dir()

    # Fixed logical IDs
    id_project = pbx_id("project:root")
    id_main_group = pbx_id("group:main")
    id_products_group = pbx_id("group:Products")

    id_app_product = pbx_id("product:FamilyPhone.app")
    id_test_product = pbx_id("product:FamilyPhoneTests.xctest")

    id_app_target = pbx_id("target:FamilyPhone")
    id_test_target = pbx_id("target:FamilyPhoneTests")

    id_app_sources_phase = pbx_id("phase:FamilyPhone:sources")
    id_app_frameworks_phase = pbx_id("phase:FamilyPhone:frameworks")
    id_app_resources_phase = pbx_id("phase:FamilyPhone:resources")
    id_app_embed_phase = pbx_id("phase:FamilyPhone:embedExtensions")

    id_test_sources_phase = pbx_id("phase:FamilyPhoneTests:sources")
    id_test_frameworks_phase = pbx_id("phase:FamilyPhoneTests:frameworks")
    id_test_resources_phase = pbx_id("phase:FamilyPhoneTests:resources")

    id_test_container_proxy = pbx_id("proxy:FamilyPhoneTests->FamilyPhone")
    id_test_dependency = pbx_id("dep:FamilyPhoneTests->FamilyPhone")

    id_proj_cfg_list = pbx_id("cfglist:project")
    id_proj_dbg = pbx_id("cfg:project:Debug")
    id_proj_rel = pbx_id("cfg:project:Release")

    id_app_cfg_list = pbx_id("cfglist:FamilyPhone")
    id_app_dbg = pbx_id("cfg:FamilyPhone:Debug")
    id_app_rel = pbx_id("cfg:FamilyPhone:Release")

    id_test_cfg_list = pbx_id("cfglist:FamilyPhoneTests")
    id_test_dbg = pbx_id("cfg:FamilyPhoneTests:Debug")
    id_test_rel = pbx_id("cfg:FamilyPhoneTests:Release")

    comments: dict[str, str] = {
        id_app_product: f"{APP_TARGET_NAME}.app",
        id_test_product: f"{TEST_TARGET_NAME}.xctest",
        id_app_target: APP_TARGET_NAME,
        id_test_target: TEST_TARGET_NAME,
        id_products_group: "Products",
    }

    file_refs: dict[str, str] = {}
    file_ref_lines: list[tuple[str, str]] = []
    all_build_files: list[tuple[str, str, str, str, str | None]] = []  # (bid, fid, fname, phase, settings)
    build_files_app_sources: list[tuple[str, str]] = []
    build_files_test_sources: list[tuple[str, str]] = []
    build_files_app_resources: list[tuple[str, str]] = []
    build_files_app_embed: list[tuple[str, str]] = []

    def add_swift_ref(rel: str) -> str:
        if rel in file_refs:
            return file_refs[rel]
        fid = pbx_id(f"fileref:{rel}")
        fname = Path(rel).name
        file_refs[rel] = fid
        comments[fid] = fname
        file_ref_lines.append(
            (
                fid,
                f"\t\t{fid} /* {fname} */ = {{isa = PBXFileReference; lastKnownFileType = sourcecode.swift; path = {q(fname)}; sourceTree = \"<group>\"; }};",
            )
        )
        return fid

    for rel in app_swift:
        fid = add_swift_ref(rel)
        fname = Path(rel).name
        bid = pbx_id(f"buildfile:app:{rel}")
        build_files_app_sources.append((bid, fname))
        all_build_files.append((bid, fid, fname, "Sources", None))

    for rel in shared_swift:
        fid = add_swift_ref(rel)
        fname = Path(rel).name
        bid = pbx_id(f"buildfile:app:{rel}")
        build_files_app_sources.append((bid, fname))
        all_build_files.append((bid, fid, fname, "Sources", None))

    for rel in test_swift:
        fid = add_swift_ref(rel)
        fname = Path(rel).name
        bid = pbx_id(f"buildfile:test:{rel}")
        build_files_test_sources.append((bid, fname))
        all_build_files.append((bid, fid, fname, "Sources", None))

    def add_plist_ref(rel: str, file_type: str):
        fid = pbx_id(f"fileref:{rel}")
        fname = Path(rel).name
        file_refs[rel] = fid
        comments[fid] = fname
        file_ref_lines.append(
            (
                fid,
                f"\t\t{fid} /* {fname} */ = {{isa = PBXFileReference; lastKnownFileType = {file_type}; path = {q(fname)}; sourceTree = \"<group>\"; }};",
            )
        )

    if has_info_plist:
        add_plist_ref(info_plist_rel, "text.plist.xml")
    if has_entitlements:
        add_plist_ref(entitlements_rel, "text.plist.entitlements")
    if has_assets:
        fid = pbx_id(f"fileref:{assets_rel}")
        bid = pbx_id(f"buildfile:app:{assets_rel}")
        file_refs[assets_rel] = fid
        comments[fid] = "Assets.xcassets"
        build_files_app_resources.append((bid, "Assets.xcassets"))
        all_build_files.append((bid, fid, "Assets.xcassets", "Resources", None))
        file_ref_lines.append(
            (
                fid,
                f"\t\t{fid} /* Assets.xcassets */ = {{isa = PBXFileReference; lastKnownFileType = folder.assetcatalog; path = Assets.xcassets; sourceTree = \"<group>\"; }};",
            )
        )

    # Extension metadata
    ext_records: list[dict] = []
    product_lines: list[tuple[str, str]] = [
        (
            id_app_product,
            f"\t\t{id_app_product} /* {APP_TARGET_NAME}.app */ = {{isa = PBXFileReference; explicitFileType = wrapper.application; includeInIndex = 0; path = {APP_TARGET_NAME}.app; sourceTree = BUILT_PRODUCTS_DIR; }};",
        ),
        (
            id_test_product,
            f"\t\t{id_test_product} /* {TEST_TARGET_NAME}.xctest */ = {{isa = PBXFileReference; explicitFileType = wrapper.cfbundle; includeInIndex = 0; path = {TEST_TARGET_NAME}.xctest; sourceTree = BUILT_PRODUCTS_DIR; }};",
        ),
    ]

    for ext in active_extensions:
        tname = ext["target"]
        prod_name = f"{tname}.appex"
        tid = pbx_id(f"target:{tname}")
        pid = pbx_id(f"product:{prod_name}")
        src_ph = pbx_id(f"phase:{tname}:sources")
        fw_ph = pbx_id(f"phase:{tname}:frameworks")
        res_ph = pbx_id(f"phase:{tname}:resources")
        cfg_list = pbx_id(f"cfglist:{tname}")
        cfg_dbg = pbx_id(f"cfg:{tname}:Debug")
        cfg_rel = pbx_id(f"cfg:{tname}:Release")
        proxy_id = pbx_id(f"proxy:{APP_TARGET_NAME}->{tname}")
        dep_id = pbx_id(f"dep:{APP_TARGET_NAME}->{tname}")
        embed_bid = pbx_id(f"buildfile:embed:{tname}")

        comments[tid] = tname
        comments[pid] = prod_name
        product_lines.append(
            (
                pid,
                f'\t\t{pid} /* {prod_name} */ = {{isa = PBXFileReference; explicitFileType = "wrapper.app-extension"; includeInIndex = 0; path = {q(prod_name)}; sourceTree = BUILT_PRODUCTS_DIR; }};',
            )
        )
        build_files_app_embed.append((embed_bid, prod_name))
        all_build_files.append((embed_bid, pid, prod_name, "Embed Foundation Extensions", "settings = {ATTRIBUTES = (RemoveHeadersOnCopy, ); }; "))

        src_entries: list[tuple[str, str]] = []
        for rel in ext["swift"]:
            fid = add_swift_ref(rel)
            fname = Path(rel).name
            bid = pbx_id(f"buildfile:{tname}:{rel}")
            src_entries.append((bid, fname))
            all_build_files.append((bid, fid, fname, "Sources", None))
        for rel in shared_swift:
            fid = add_swift_ref(rel)
            fname = Path(rel).name
            bid = pbx_id(f"buildfile:{tname}:{rel}")
            src_entries.append((bid, fname))
            all_build_files.append((bid, fid, fname, "Sources", None))

        if ext["info_rel"]:
            add_plist_ref(ext["info_rel"], "text.plist.xml")
        if ext["ent_rel"]:
            add_plist_ref(ext["ent_rel"], "text.plist.entitlements")

        ext_records.append({
            **ext,
            "tid": tid,
            "pid": pid,
            "prod_name": prod_name,
            "src_ph": src_ph,
            "fw_ph": fw_ph,
            "res_ph": res_ph,
            "cfg_list": cfg_list,
            "cfg_dbg": cfg_dbg,
            "cfg_rel": cfg_rel,
            "proxy_id": proxy_id,
            "dep_id": dep_id,
            "src_entries": src_entries,
        })

    app_root_gid, app_groups = _build_group_tree(app_dir, APP_TARGET_NAME, file_refs, comments) if app_dir.is_dir() else (None, [])
    shared_root_gid, shared_groups = _build_group_tree(shared_dir, SHARED_DIR_NAME, file_refs, comments) if shared_dir.is_dir() else (None, [])
    ext_root_gid, ext_groups = _build_group_tree(extensions_root, EXTENSIONS_DIR_NAME, file_refs, comments) if active_extensions else (None, [])
    test_root_gid, test_groups = _build_group_tree(test_dir, TEST_TARGET_NAME, file_refs, comments) if test_dir.is_dir() else (None, [])

    lines: list[str] = []
    lines.append("// !$*UTF8*$!")
    lines.append("{")
    lines.append("\tarchiveVersion = 1;")
    lines.append("\tclasses = {")
    lines.append("\t};")
    lines.append("\tobjectVersion = 56;")
    lines.append("\tobjects = {")

    # PBXBuildFile
    lines.append("")
    lines.append("/* Begin PBXBuildFile section */")
    for bid, fid, fname, phase, settings in sorted(all_build_files, key=lambda x: x[0]):
        extra = settings or ""
        lines.append(
            f"\t\t{bid} /* {fname} in {phase} */ = {{isa = PBXBuildFile; fileRef = {fid} /* {fname} */; {extra}}};"
        )
    lines.append("/* End PBXBuildFile section */")

    # PBXContainerItemProxy
    lines.append("")
    lines.append("/* Begin PBXContainerItemProxy section */")
    proxies = [(id_test_container_proxy, id_app_target, APP_TARGET_NAME)] + [
        (e["proxy_id"], e["tid"], e["target"]) for e in ext_records
    ]
    for proxy_id, remote_id, remote_info in sorted(proxies, key=lambda x: x[0]):
        lines.append(f"\t\t{proxy_id} /* PBXContainerItemProxy */ = {{")
        lines.append("\t\t\tisa = PBXContainerItemProxy;")
        lines.append(f"\t\t\tcontainerPortal = {id_project} /* Project object */;")
        lines.append("\t\t\tproxyType = 1;")
        lines.append(f"\t\t\tremoteGlobalIDString = {remote_id};")
        lines.append(f"\t\t\tremoteInfo = {q(remote_info)};")
        lines.append("\t\t};")
    lines.append("/* End PBXContainerItemProxy section */")

    # PBXCopyFilesBuildPhase (Embed Foundation Extensions)
    lines.append("")
    lines.append("/* Begin PBXCopyFilesBuildPhase section */")
    if ext_records:
        lines.append(f"\t\t{id_app_embed_phase} /* Embed Foundation Extensions */ = {{")
        lines.append("\t\t\tisa = PBXCopyFilesBuildPhase;")
        lines.append("\t\t\tbuildActionMask = 2147483647;")
        lines.append('\t\t\tdstPath = "";')
        lines.append("\t\t\tdstSubfolderSpec = 13;")
        lines.append("\t\t\tfiles = (")
        for bid, pname in build_files_app_embed:
            lines.append(f"\t\t\t\t{bid} /* {pname} in Embed Foundation Extensions */,")
        lines.append("\t\t\t);")
        lines.append('\t\t\tname = "Embed Foundation Extensions";')
        lines.append("\t\t\trunOnlyForDeploymentPostprocessing = 0;")
        lines.append("\t\t};")
    lines.append("/* End PBXCopyFilesBuildPhase section */")

    # PBXFileReference
    lines.append("")
    lines.append("/* Begin PBXFileReference section */")
    for _, line in sorted(file_ref_lines + product_lines, key=lambda x: x[0]):
        lines.append(line)
    lines.append("/* End PBXFileReference section */")

    # PBXFrameworksBuildPhase
    lines.append("")
    lines.append("/* Begin PBXFrameworksBuildPhase section */")
    fw_phases = [id_app_frameworks_phase, id_test_frameworks_phase] + [e["fw_ph"] for e in ext_records]
    for ph_id in sorted(fw_phases):
        lines.append(f"\t\t{ph_id} /* Frameworks */ = {{")
        lines.append("\t\t\tisa = PBXFrameworksBuildPhase;")
        lines.append("\t\t\tbuildActionMask = 2147483647;")
        lines.append("\t\t\tfiles = (")
        lines.append("\t\t\t);")
        lines.append("\t\t\trunOnlyForDeploymentPostprocessing = 0;")
        lines.append("\t\t};")
    lines.append("/* End PBXFrameworksBuildPhase section */")

    # PBXGroup
    lines.append("")
    lines.append("/* Begin PBXGroup section */")
    main_children = [g for g in (app_root_gid, shared_root_gid, ext_root_gid, test_root_gid, id_products_group) if g]
    lines.append(f"\t\t{id_main_group} = {{")
    lines.append("\t\t\tisa = PBXGroup;")
    lines.append("\t\t\tchildren = (")
    for cid in main_children:
        lines.append(f"\t\t\t\t{cid} /* {comments.get(cid, cid)} */,")
    lines.append("\t\t\t);")
    lines.append("\t\t\tsourceTree = \"<group>\";")
    lines.append("\t\t};")

    lines.append(f"\t\t{id_products_group} /* Products */ = {{")
    lines.append("\t\t\tisa = PBXGroup;")
    lines.append("\t\t\tchildren = (")
    lines.append(f"\t\t\t\t{id_app_product} /* {APP_TARGET_NAME}.app */,")
    lines.append(f"\t\t\t\t{id_test_product} /* {TEST_TARGET_NAME}.xctest */,")
    for e in ext_records:
        lines.append(f"\t\t\t\t{e['pid']} /* {e['prod_name']} */,")
    lines.append("\t\t\t);")
    lines.append("\t\t\tname = Products;")
    lines.append("\t\t\tsourceTree = \"<group>\";")
    lines.append("\t\t};")

    all_groups = app_groups + shared_groups + ext_groups + test_groups
    for gid, name, children, path_attr in sorted(all_groups, key=lambda x: x[0]):
        lines.append(f"\t\t{gid} /* {name} */ = {{")
        lines.append("\t\t\tisa = PBXGroup;")
        lines.append("\t\t\tchildren = (")
        for cid in children:
            lines.append(f"\t\t\t\t{cid} /* {comments.get(cid, cid)} */,")
        lines.append("\t\t\t);")
        lines.append(f"\t\t\tpath = {q(path_attr)};")
        lines.append("\t\t\tsourceTree = \"<group>\";")
        lines.append("\t\t};")
    lines.append("/* End PBXGroup section */")

    # PBXNativeTarget
    lines.append("")
    lines.append("/* Begin PBXNativeTarget section */")
    lines.append(f"\t\t{id_app_target} /* {APP_TARGET_NAME} */ = {{")
    lines.append("\t\t\tisa = PBXNativeTarget;")
    lines.append(f"\t\t\tbuildConfigurationList = {id_app_cfg_list} /* Build configuration list for PBXNativeTarget \"{APP_TARGET_NAME}\" */;")
    lines.append("\t\t\tbuildPhases = (")
    lines.append(f"\t\t\t\t{id_app_sources_phase} /* Sources */,")
    lines.append(f"\t\t\t\t{id_app_frameworks_phase} /* Frameworks */,")
    lines.append(f"\t\t\t\t{id_app_resources_phase} /* Resources */,")
    if ext_records:
        lines.append(f"\t\t\t\t{id_app_embed_phase} /* Embed Foundation Extensions */,")
    lines.append("\t\t\t);")
    lines.append("\t\t\tbuildRules = (")
    lines.append("\t\t\t);")
    lines.append("\t\t\tdependencies = (")
    for e in ext_records:
        lines.append(f"\t\t\t\t{e['dep_id']} /* PBXTargetDependency */,")
    lines.append("\t\t\t);")
    lines.append(f"\t\t\tname = {q(APP_TARGET_NAME)};")
    lines.append(f"\t\t\tproductName = {q(APP_TARGET_NAME)};")
    lines.append(f"\t\t\tproductReference = {id_app_product} /* {APP_TARGET_NAME}.app */;")
    lines.append('\t\t\tproductType = "com.apple.product-type.application";')
    lines.append("\t\t};")

    lines.append(f"\t\t{id_test_target} /* {TEST_TARGET_NAME} */ = {{")
    lines.append("\t\t\tisa = PBXNativeTarget;")
    lines.append(f"\t\t\tbuildConfigurationList = {id_test_cfg_list} /* Build configuration list for PBXNativeTarget \"{TEST_TARGET_NAME}\" */;")
    lines.append("\t\t\tbuildPhases = (")
    lines.append(f"\t\t\t\t{id_test_sources_phase} /* Sources */,")
    lines.append(f"\t\t\t\t{id_test_frameworks_phase} /* Frameworks */,")
    lines.append(f"\t\t\t\t{id_test_resources_phase} /* Resources */,")
    lines.append("\t\t\t);")
    lines.append("\t\t\tbuildRules = (")
    lines.append("\t\t\t);")
    lines.append("\t\t\tdependencies = (")
    lines.append(f"\t\t\t\t{id_test_dependency} /* PBXTargetDependency */,")
    lines.append("\t\t\t);")
    lines.append(f"\t\t\tname = {q(TEST_TARGET_NAME)};")
    lines.append(f"\t\t\tproductName = {q(TEST_TARGET_NAME)};")
    lines.append(f"\t\t\tproductReference = {id_test_product} /* {TEST_TARGET_NAME}.xctest */;")
    lines.append('\t\t\tproductType = "com.apple.product-type.bundle.unit-test";')
    lines.append("\t\t};")

    for e in ext_records:
        tname = e["target"]
        lines.append(f"\t\t{e['tid']} /* {tname} */ = {{")
        lines.append("\t\t\tisa = PBXNativeTarget;")
        lines.append(f"\t\t\tbuildConfigurationList = {e['cfg_list']} /* Build configuration list for PBXNativeTarget \"{tname}\" */;")
        lines.append("\t\t\tbuildPhases = (")
        lines.append(f"\t\t\t\t{e['src_ph']} /* Sources */,")
        lines.append(f"\t\t\t\t{e['fw_ph']} /* Frameworks */,")
        lines.append(f"\t\t\t\t{e['res_ph']} /* Resources */,")
        lines.append("\t\t\t);")
        lines.append("\t\t\tbuildRules = (")
        lines.append("\t\t\t);")
        lines.append("\t\t\tdependencies = (")
        lines.append("\t\t\t);")
        lines.append(f"\t\t\tname = {q(tname)};")
        lines.append(f"\t\t\tproductName = {q(tname)};")
        lines.append(f"\t\t\tproductReference = {e['pid']} /* {e['prod_name']} */;")
        lines.append('\t\t\tproductType = "com.apple.product-type.app-extension";')
        lines.append("\t\t};")
    lines.append("/* End PBXNativeTarget section */")

    # PBXProject
    lines.append("")
    lines.append("/* Begin PBXProject section */")
    lines.append(f"\t\t{id_project} /* Project object */ = {{")
    lines.append("\t\t\tisa = PBXProject;")
    lines.append("\t\t\tattributes = {")
    lines.append("\t\t\t\tBuildIndependentTargetsInParallel = 1;")
    lines.append("\t\t\t\tLastSwiftUpdateCheck = 1600;")
    lines.append("\t\t\t\tLastUpgradeCheck = 1600;")
    lines.append("\t\t\t\tTargetAttributes = {")
    lines.append(f"\t\t\t\t\t{id_app_target} = {{")
    lines.append("\t\t\t\t\t\tCreatedOnToolsVersion = 16.0;")
    lines.append(f"\t\t\t\t\t\tDevelopmentTeam = {TEAM_ID};")
    lines.append("\t\t\t\t\t\tProvisioningStyle = Automatic;")
    lines.append("\t\t\t\t\t};")
    lines.append(f"\t\t\t\t\t{id_test_target} = {{")
    lines.append("\t\t\t\t\t\tCreatedOnToolsVersion = 16.0;")
    lines.append(f"\t\t\t\t\t\tDevelopmentTeam = {TEAM_ID};")
    lines.append("\t\t\t\t\t\tProvisioningStyle = Automatic;")
    lines.append(f"\t\t\t\t\t\tTestTargetID = {id_app_target};")
    lines.append("\t\t\t\t\t};")
    for e in ext_records:
        lines.append(f"\t\t\t\t\t{e['tid']} = {{")
        lines.append("\t\t\t\t\t\tCreatedOnToolsVersion = 16.0;")
        lines.append(f"\t\t\t\t\t\tDevelopmentTeam = {TEAM_ID};")
        lines.append("\t\t\t\t\t\tProvisioningStyle = Automatic;")
        lines.append("\t\t\t\t\t};")
    lines.append("\t\t\t\t};")
    lines.append("\t\t\t};")
    lines.append(f"\t\t\tbuildConfigurationList = {id_proj_cfg_list} /* Build configuration list for PBXProject \"{APP_TARGET_NAME}\" */;")
    lines.append('\t\t\tcompatibilityVersion = "Xcode 14.0";')
    lines.append("\t\t\tdevelopmentRegion = en;")
    lines.append("\t\t\thasScannedForEncodings = 0;")
    lines.append("\t\t\tknownRegions = (")
    lines.append("\t\t\t\ten,")
    lines.append("\t\t\t\tBase,")
    lines.append("\t\t\t);")
    lines.append(f"\t\t\tmainGroup = {id_main_group};")
    lines.append(f"\t\t\tproductRefGroup = {id_products_group} /* Products */;")
    lines.append('\t\t\tprojectDirPath = "";')
    lines.append('\t\t\tprojectRoot = "";')
    lines.append("\t\t\ttargets = (")
    lines.append(f"\t\t\t\t{id_app_target} /* {APP_TARGET_NAME} */,")
    lines.append(f"\t\t\t\t{id_test_target} /* {TEST_TARGET_NAME} */,")
    for e in ext_records:
        lines.append(f"\t\t\t\t{e['tid']} /* {e['target']} */,")
    lines.append("\t\t\t);")
    lines.append("\t\t};")
    lines.append("/* End PBXProject section */")

    # PBXResourcesBuildPhase
    lines.append("")
    lines.append("/* Begin PBXResourcesBuildPhase section */")
    lines.append(f"\t\t{id_app_resources_phase} /* Resources */ = {{")
    lines.append("\t\t\tisa = PBXResourcesBuildPhase;")
    lines.append("\t\t\tbuildActionMask = 2147483647;")
    lines.append("\t\t\tfiles = (")
    for bid, fname in build_files_app_resources:
        lines.append(f"\t\t\t\t{bid} /* {fname} in Resources */,")
    lines.append("\t\t\t);")
    lines.append("\t\t\trunOnlyForDeploymentPostprocessing = 0;")
    lines.append("\t\t};")
    for rph in [id_test_resources_phase] + [e["res_ph"] for e in ext_records]:
        lines.append(f"\t\t{rph} /* Resources */ = {{")
        lines.append("\t\t\tisa = PBXResourcesBuildPhase;")
        lines.append("\t\t\tbuildActionMask = 2147483647;")
        lines.append("\t\t\tfiles = (")
        lines.append("\t\t\t);")
        lines.append("\t\t\trunOnlyForDeploymentPostprocessing = 0;")
        lines.append("\t\t};")
    lines.append("/* End PBXResourcesBuildPhase section */")

    # PBXSourcesBuildPhase
    lines.append("")
    lines.append("/* Begin PBXSourcesBuildPhase section */")
    for sph, entries in [
        (id_app_sources_phase, build_files_app_sources),
        (id_test_sources_phase, build_files_test_sources),
    ] + [(e["src_ph"], e["src_entries"]) for e in ext_records]:
        lines.append(f"\t\t{sph} /* Sources */ = {{")
        lines.append("\t\t\tisa = PBXSourcesBuildPhase;")
        lines.append("\t\t\tbuildActionMask = 2147483647;")
        lines.append("\t\t\tfiles = (")
        for bid, fname in entries:
            lines.append(f"\t\t\t\t{bid} /* {fname} in Sources */,")
        lines.append("\t\t\t);")
        lines.append("\t\t\trunOnlyForDeploymentPostprocessing = 0;")
        lines.append("\t\t};")
    lines.append("/* End PBXSourcesBuildPhase section */")

    # PBXTargetDependency
    lines.append("")
    lines.append("/* Begin PBXTargetDependency section */")
    deps = [(id_test_dependency, id_app_target, id_test_container_proxy)] + [
        (e["dep_id"], e["tid"], e["proxy_id"]) for e in ext_records
    ]
    for dep_id, target_id, proxy_id in sorted(deps, key=lambda x: x[0]):
        lines.append(f"\t\t{dep_id} /* PBXTargetDependency */ = {{")
        lines.append("\t\t\tisa = PBXTargetDependency;")
        lines.append(f"\t\t\ttarget = {target_id} /* {comments.get(target_id, target_id)} */;")
        lines.append(f"\t\t\ttargetProxy = {proxy_id} /* PBXContainerItemProxy */;")
        lines.append("\t\t};")
    lines.append("/* End PBXTargetDependency section */")

    # XCBuildConfiguration
    def emit_cfg(cid: str, name: str, settings: dict[str, str | list[str]]):
        lines.append(f"\t\t{cid} /* {name} */ = {{")
        lines.append("\t\t\tisa = XCBuildConfiguration;")
        lines.append("\t\t\tbuildSettings = {")
        for key in sorted(settings.keys()):
            val = settings[key]
            if isinstance(val, list):
                lines.append(f"\t\t\t\t{key} = (")
                for item in val:
                    lines.append(f"\t\t\t\t\t{q(item)},")
                lines.append("\t\t\t\t);")
            else:
                lines.append(f"\t\t\t\t{key} = {q(val)};")
        lines.append("\t\t\t};")
        lines.append(f"\t\t\tname = {name};")
        lines.append("\t\t};")

    proj_common: dict[str, str | list[str]] = {
        "ALWAYS_SEARCH_USER_PATHS": "NO",
        "ASSETCATALOG_COMPILER_GENERATE_SWIFT_ASSET_SYMBOL_EXTENSIONS": "YES",
        "CLANG_ANALYZER_NONNULL": "YES",
        "CLANG_CXX_LANGUAGE_STANDARD": "gnu++20",
        "CLANG_ENABLE_MODULES": "YES",
        "CLANG_ENABLE_OBJC_ARC": "YES",
        "CLANG_WARN_BLOCK_CAPTURE_AUTORELEASING": "YES",
        "CLANG_WARN_BOOL_CONVERSION": "YES",
        "CLANG_WARN_COMMA": "YES",
        "CLANG_WARN_CONSTANT_CONVERSION": "YES",
        "CLANG_WARN_DEPRECATED_OBJC_IMPLEMENTATIONS": "YES",
        "CLANG_WARN_EMPTY_BODY": "YES",
        "CLANG_WARN_ENUM_CONVERSION": "YES",
        "CLANG_WARN_INFINITE_RECURSION": "YES",
        "CLANG_WARN_INT_CONVERSION": "YES",
        "CLANG_WARN_NON_LITERAL_NULL_CONVERSION": "YES",
        "CLANG_WARN_OBJC_IMPLICIT_RETAIN_SELF": "YES",
        "CLANG_WARN_OBJC_LITERAL_CONVERSION": "YES",
        "CLANG_WARN_QUOTED_INCLUDE_IN_FRAMEWORK_HEADER": "YES",
        "CLANG_WARN_RANGE_LOOP_ANALYSIS": "YES",
        "CLANG_WARN_STRICT_PROTOTYPES": "YES",
        "CLANG_WARN_SUSPICIOUS_MOVE": "YES",
        "CLANG_WARN_UNREACHABLE_CODE": "YES",
        "CLANG_WARN__DUPLICATE_METHOD_MATCH": "YES",
        "COPY_PHASE_STRIP": "NO",
        "ENABLE_STRICT_OBJC_MSGSEND": "YES",
        "ENABLE_USER_SCRIPT_SANDBOXING": "YES",
        "GCC_C_LANGUAGE_STANDARD": "gnu17",
        "GCC_NO_COMMON_BLOCKS": "YES",
        "GCC_WARN_64_TO_32_BIT_CONVERSION": "YES",
        "GCC_WARN_ABOUT_RETURN_TYPE": "YES",
        "GCC_WARN_UNDECLARED_SELECTOR": "YES",
        "GCC_WARN_UNINITIALIZED_AUTOS": "YES",
        "GCC_WARN_UNUSED_FUNCTION": "YES",
        "GCC_WARN_UNUSED_VARIABLE": "YES",
        "IPHONEOS_DEPLOYMENT_TARGET": DEPLOYMENT_TARGET,
        "LOCALIZATION_PREFERS_STRING_CATALOGS": "YES",
        "SDKROOT": "iphoneos",
        "SWIFT_VERSION": SWIFT_VERSION,
    }
    proj_dbg = {
        **proj_common,
        "DEBUG_INFORMATION_FORMAT": "dwarf",
        "ENABLE_TESTABILITY": "YES",
        "GCC_DYNAMIC_NO_PIC": "NO",
        "GCC_OPTIMIZATION_LEVEL": "0",
        "GCC_PREPROCESSOR_DEFINITIONS": ["DEBUG=1", "$(inherited)"],
        "MTL_ENABLE_DEBUG_INFO": "INCLUDE_SOURCE",
        "ONLY_ACTIVE_ARCH": "YES",
        "SWIFT_ACTIVE_COMPILATION_CONDITIONS": "DEBUG $(inherited)",
        "SWIFT_OPTIMIZATION_LEVEL": "-Onone",
    }
    proj_rel = {
        **proj_common,
        "DEBUG_INFORMATION_FORMAT": "dwarf-with-dsym",
        "ENABLE_NS_ASSERTIONS": "NO",
        "MTL_ENABLE_DEBUG_INFO": "NO",
        "SWIFT_COMPILATION_MODE": "wholemodule",
        "VALIDATE_PRODUCT": "YES",
    }

    app_common: dict[str, str | list[str]] = {
        "ASSETCATALOG_COMPILER_APPICON_NAME": "AppIcon",
        "CODE_SIGN_STYLE": "Automatic",
        "CURRENT_PROJECT_VERSION": CURRENT_PROJECT_VERSION,
        "DEVELOPMENT_TEAM": TEAM_ID,
        "ENABLE_PREVIEWS": "YES",
        "GENERATE_INFOPLIST_FILE": "NO",
        "INFOPLIST_FILE": f"{APP_TARGET_NAME}/Info.plist",
        "IPHONEOS_DEPLOYMENT_TARGET": DEPLOYMENT_TARGET,
        "LD_RUNPATH_SEARCH_PATHS": ["$(inherited)", "@executable_path/Frameworks"],
        "MARKETING_VERSION": MARKETING_VERSION,
        "PRODUCT_BUNDLE_IDENTIFIER": APP_BUNDLE_ID,
        "PRODUCT_NAME": "$(TARGET_NAME)",
        "SUPPORTED_PLATFORMS": "iphoneos iphonesimulator",
        "SUPPORTS_MACCATALYST": "NO",
        "SWIFT_EMIT_LOC_STRINGS": "YES",
        "SWIFT_VERSION": SWIFT_VERSION,
        "TARGETED_DEVICE_FAMILY": "1",
    }
    if has_entitlements:
        app_common["CODE_SIGN_ENTITLEMENTS"] = entitlements_rel

    test_common: dict[str, str | list[str]] = {
        "BUNDLE_LOADER": "$(TEST_HOST)",
        "CODE_SIGN_STYLE": "Automatic",
        "CURRENT_PROJECT_VERSION": CURRENT_PROJECT_VERSION,
        "DEVELOPMENT_TEAM": TEAM_ID,
        "GENERATE_INFOPLIST_FILE": "YES",
        "IPHONEOS_DEPLOYMENT_TARGET": DEPLOYMENT_TARGET,
        "LD_RUNPATH_SEARCH_PATHS": ["$(inherited)", "@executable_path/Frameworks", "@loader_path/Frameworks"],
        "MARKETING_VERSION": MARKETING_VERSION,
        "PRODUCT_BUNDLE_IDENTIFIER": TEST_BUNDLE_ID,
        "PRODUCT_NAME": "$(TARGET_NAME)",
        "SWIFT_EMIT_LOC_STRINGS": "NO",
        "SWIFT_VERSION": SWIFT_VERSION,
        "TARGETED_DEVICE_FAMILY": "1",
        "TEST_HOST": f"$(BUILT_PRODUCTS_DIR)/{APP_TARGET_NAME}.app/{APP_TARGET_NAME}",
    }

    lines.append("")
    lines.append("/* Begin XCBuildConfiguration section */")
    emit_cfg(id_proj_dbg, "Debug", proj_dbg)
    emit_cfg(id_proj_rel, "Release", proj_rel)
    emit_cfg(id_app_dbg, "Debug", app_common)
    emit_cfg(id_app_rel, "Release", app_common)
    emit_cfg(id_test_dbg, "Debug", test_common)
    emit_cfg(id_test_rel, "Release", test_common)
    for e in ext_records:
        ext_cfg: dict[str, str | list[str]] = {
            "APPLICATION_EXTENSION_API_ONLY": "YES",
            "CODE_SIGN_STYLE": "Automatic",
            "CURRENT_PROJECT_VERSION": CURRENT_PROJECT_VERSION,
            "DEVELOPMENT_TEAM": TEAM_ID,
            "GENERATE_INFOPLIST_FILE": "NO",
            "INFOPLIST_FILE": e["info_rel"],
            "IPHONEOS_DEPLOYMENT_TARGET": DEPLOYMENT_TARGET,
            "LD_RUNPATH_SEARCH_PATHS": [
                "$(inherited)",
                "@executable_path/Frameworks",
                "@executable_path/../../Frameworks",
            ],
            "MARKETING_VERSION": MARKETING_VERSION,
            "PRODUCT_BUNDLE_IDENTIFIER": e["bundle_id"],
            "PRODUCT_NAME": "$(TARGET_NAME)",
            "SKIP_INSTALL": "YES",
            "SUPPORTED_PLATFORMS": "iphoneos iphonesimulator",
            "SUPPORTS_MACCATALYST": "NO",
            "SWIFT_EMIT_LOC_STRINGS": "NO",
            "SWIFT_VERSION": SWIFT_VERSION,
            "TARGETED_DEVICE_FAMILY": "1",
        }
        if e["ent_rel"]:
            ext_cfg["CODE_SIGN_ENTITLEMENTS"] = e["ent_rel"]
        emit_cfg(e["cfg_dbg"], "Debug", ext_cfg)
        emit_cfg(e["cfg_rel"], "Release", ext_cfg)
    lines.append("/* End XCBuildConfiguration section */")

    # XCConfigurationList
    def emit_cfg_list(lid: str, comment: str, dbg_id: str, rel_id: str):
        lines.append(f"\t\t{lid} /* {comment} */ = {{")
        lines.append("\t\t\tisa = XCConfigurationList;")
        lines.append("\t\t\tbuildConfigurations = (")
        lines.append(f"\t\t\t\t{dbg_id} /* Debug */,")
        lines.append(f"\t\t\t\t{rel_id} /* Release */,")
        lines.append("\t\t\t);")
        lines.append("\t\t\tdefaultConfigurationIsVisible = 0;")
        lines.append("\t\t\tdefaultConfigurationName = Release;")
        lines.append("\t\t};")

    lines.append("")
    lines.append("/* Begin XCConfigurationList section */")
    emit_cfg_list(id_proj_cfg_list, f'Build configuration list for PBXProject "{APP_TARGET_NAME}"', id_proj_dbg, id_proj_rel)
    emit_cfg_list(id_app_cfg_list, f'Build configuration list for PBXNativeTarget "{APP_TARGET_NAME}"', id_app_dbg, id_app_rel)
    emit_cfg_list(id_test_cfg_list, f'Build configuration list for PBXNativeTarget "{TEST_TARGET_NAME}"', id_test_dbg, id_test_rel)
    for e in ext_records:
        emit_cfg_list(e["cfg_list"], f'Build configuration list for PBXNativeTarget "{e["target"]}"', e["cfg_dbg"], e["cfg_rel"])
    lines.append("/* End XCConfigurationList section */")

    lines.append("\t};")
    lines.append(f"\trootObject = {id_project} /* Project object */;")
    lines.append("}")
    lines.append("")

    pbxproj_path = xcodeproj_dir / "project.pbxproj"
    pbxproj_path.write_text("\n".join(lines), encoding="utf-8")

    # Shared Xcode scheme
    scheme_xml = f"""<?xml version="1.0" encoding="UTF-8"?>
<Scheme
   LastUpgradeVersion = "1600"
   version = "1.7">
   <BuildAction
      parallelizeBuildables = "YES"
      buildImplicitDependencies = "YES">
      <BuildActionEntries>
         <BuildActionEntry
            buildForTesting = "YES"
            buildForRunning = "YES"
            buildForProfiling = "YES"
            buildForArchiving = "YES"
            buildForAnalyzing = "YES">
            <BuildableReference
               BuildableIdentifier = "primary"
               BlueprintIdentifier = "{id_app_target}"
               BuildableName = "{APP_TARGET_NAME}.app"
               BlueprintName = "{APP_TARGET_NAME}"
               ReferencedContainer = "container:{APP_TARGET_NAME}.xcodeproj">
            </BuildableReference>
         </BuildActionEntry>
      </BuildActionEntries>
   </BuildAction>
   <TestAction
      buildConfiguration = "Debug"
      selectedDebuggerIdentifier = "Xcode.DebuggerFoundation.Debugger.LLDB"
      selectedLauncherIdentifier = "Xcode.DebuggerFoundation.Launcher.LLDB"
      shouldUseLaunchSchemeArgsEnv = "YES"
      shouldAutocreateTestPlan = "NO">
      <Testables>
         <TestableReference
            skipped = "NO"
            parallelizable = "YES">
            <BuildableReference
               BuildableIdentifier = "primary"
               BlueprintIdentifier = "{id_test_target}"
               BuildableName = "{TEST_TARGET_NAME}.xctest"
               BlueprintName = "{TEST_TARGET_NAME}"
               ReferencedContainer = "container:{APP_TARGET_NAME}.xcodeproj">
            </BuildableReference>
         </TestableReference>
      </Testables>
   </TestAction>
   <LaunchAction
      buildConfiguration = "Debug"
      selectedDebuggerIdentifier = "Xcode.DebuggerFoundation.Debugger.LLDB"
      selectedLauncherIdentifier = "Xcode.DebuggerFoundation.Launcher.LLDB"
      launchStyle = "0"
      useCustomWorkingDirectory = "NO"
      ignoresPersistentStateOnLaunch = "NO"
      debugDocumentVersioning = "YES"
      debugServiceExtension = "internal"
      allowLocationSimulation = "YES">
      <BuildableProductRunnable
         runnableDebuggingMode = "0">
         <BuildableReference
            BuildableIdentifier = "primary"
            BlueprintIdentifier = "{id_app_target}"
            BuildableName = "{APP_TARGET_NAME}.app"
            BlueprintName = "{APP_TARGET_NAME}"
            ReferencedContainer = "container:{APP_TARGET_NAME}.xcodeproj">
         </BuildableReference>
      </BuildableProductRunnable>
   </LaunchAction>
   <ProfileAction
      buildConfiguration = "Release"
      shouldUseLaunchSchemeArgsEnv = "YES"
      savedToolIdentifier = ""
      useCustomWorkingDirectory = "NO"
      debugDocumentVersioning = "YES">
      <BuildableProductRunnable
         runnableDebuggingMode = "0">
         <BuildableReference
            BuildableIdentifier = "primary"
            BlueprintIdentifier = "{id_app_target}"
            BuildableName = "{APP_TARGET_NAME}.app"
            BlueprintName = "{APP_TARGET_NAME}"
            ReferencedContainer = "container:{APP_TARGET_NAME}.xcodeproj">
         </BuildableReference>
      </BuildableProductRunnable>
   </ProfileAction>
   <AnalyzeAction
      buildConfiguration = "Debug">
   </AnalyzeAction>
   <ArchiveAction
      buildConfiguration = "Release"
      revealArchiveInOrganizer = "YES">
   </ArchiveAction>
</Scheme>
"""
    scheme_path = schemes_dir / f"{APP_TARGET_NAME}.xcscheme"
    scheme_path.write_text(scheme_xml, encoding="utf-8")

    return {
        "projectPath": str(pbxproj_path),
        "schemePath": str(scheme_path),
        "marketingVersion": MARKETING_VERSION,
        "appSwiftCount": len(app_swift),
        "sharedSwiftCount": len(shared_swift),
        "extensionTargets": [e["target"] for e in ext_records],
        "testSwiftCount": len(test_swift),
        "hasInfoPlist": has_info_plist,
        "hasAssetsCatalog": has_assets,
    }


def main() -> int:
    repo_root = Path(__file__).resolve().parent.parent
    result = generate_project(repo_root / "ios")
    print(json.dumps(result, indent=2))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
