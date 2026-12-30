#!/usr/bin/env python3
"""Build and validate an Ad Hoc IPA and optionally install it over the same app."""
import argparse
import datetime as dt
import hashlib
import json
import os
from pathlib import Path
import plistlib
import re
import subprocess
import tempfile
import time

ROOT = Path(__file__).resolve().parent


def local_setting(name):
    """Read the owner's signing identity from Local.xcconfig, which git ignores."""
    path = ROOT / "Local.xcconfig"
    text = path.read_text() if path.exists() else ""
    match = re.search(rf"^\s*{name}\s*=\s*(\S+)\s*$", text, re.M)
    if not match:
        raise SystemExit(f"{name} is missing. Copy Local.xcconfig.example to Local.xcconfig and fill it in.")
    return match[1]


def apple_key():
    """Sign with an App Store Connect key instead of the account in Xcode, when private/apple-key/ has one.

    It holds the downloaded AuthKey_KEYID.p8 and issuer.txt. Git ignores that folder.
    """
    folder = ROOT.parent / "private" / "apple-key"
    keys = list(folder.glob("AuthKey_*.p8"))
    if not keys:
        return []
    issuer = folder / "issuer.txt"
    if len(keys) != 1 or not issuer.exists():
        raise SystemExit("private/apple-key needs exactly one AuthKey_*.p8 file and issuer.txt.")
    return ["-authenticationKeyPath", str(keys[0]), "-authenticationKeyID", keys[0].stem.split("_", 1)[1],
            "-authenticationKeyIssuerID", issuer.read_text().strip()]


BUNDLE = local_setting("NAMA_BUNDLE_ID")
TEAM = local_setting("DEVELOPMENT_TEAM")
STATE = ROOT / "build" / "release-identity.json"


def require(condition, message):
    if not condition:
        raise RuntimeError(message)


def run(command, timeout=30, log=None):
    if log is None:
        result = subprocess.run(command, capture_output=True, timeout=timeout)
        if result.returncode:
            raise RuntimeError(f"{' '.join(command[:2])} failed")
        return result.stdout
    with log.open("wb") as output:
        os.chmod(log, 0o600)
        result = subprocess.run(command, stdout=output, stderr=subprocess.STDOUT, timeout=timeout)
    require(result.returncode == 0, f"{' '.join(command[:2])} failed. See {log} locally.")


def read_device_json(device, command):
    # CoreDevice's output contains UDIDs. Keep it in a private temporary directory.
    with tempfile.TemporaryDirectory(prefix="nama-device-") as directory:
        output = Path(directory) / "result.json"
        try:
            run(["xcrun", "devicectl", "device", "info", *command, "--device", device,
                 "--timeout", "25", "--json-output", str(output)], timeout=35)
        except (RuntimeError, subprocess.TimeoutExpired):
            raise RuntimeError(f"Could not obtain {command[0]} from {device}. Unlock and reconnect before installing.") from None
        return json.loads(output.read_text())["result"]


def paired_devices(names):
    with tempfile.TemporaryDirectory(prefix="nama-inventory-") as directory:
        output = Path(directory) / "result.json"
        run(["xcrun", "devicectl", "list", "devices", "--timeout", "20", "--json-output", str(output)], timeout=30)
        devices = json.loads(output.read_text())["result"]["devices"]
    result = {}
    for name in names:
        matches = [d for d in devices if d.get("deviceProperties", {}).get("name") == name]
        require(len(matches) == 1, f"Could not uniquely identify paired device {name}.")
        udid = matches[0].get("hardwareProperties", {}).get("udid")
        require(udid, "Paired device does not expose a registration identifier.")
        result[name] = udid
    return result


def device_info(device):
    result = read_device_json(device, ["details"])
    udid = result.get("hardwareProperties", {}).get("udid")
    if not udid:
        udid = result.get("properties", {}).get("hardware", {}).get("udid")
    require(udid, "Unable to identify the connected physical device.")
    return udid


def installed(device):
    # A device that was just woken can answer with an empty list for a moment.
    for wait in (0, 2, 4):
        time.sleep(wait)
        result = read_device_json(device, ["apps", "--bundle-id", BUNDLE, "--include-all-apps"])
        apps = [app for app in result.get("apps", []) if app.get("bundleIdentifier") == BUNDLE]
        if apps:
            break
    require(len(apps) <= 1, "Ambiguous installed application identity.")
    return apps[0] if apps else None


def installed_build(app):
    if not app:
        return 0
    value = str(app.get("bundleVersion") or app.get("buildVersion") or "")
    require(value.isdecimal(), "CoreDevice did not return the installed build number.")
    return int(value)


def receipt_key(udid):
    return hashlib.sha256(udid.encode()).hexdigest()


def save_state(state):
    STATE.parent.mkdir(parents=True, exist_ok=True)
    temporary = STATE.with_suffix(".tmp")
    temporary.write_text(json.dumps(state, indent=2) + "\n")
    temporary.chmod(0o600)
    temporary.replace(STATE)


def verify_installed(app, state, udid):
    if app is None:
        require(receipt_key(udid) not in state.get("devices", {}),
                "A previously installed app is missing. Stop to investigate before installing.")
        return
    key = receipt_key(udid)
    recorded = state.get("devices", {}).get(key)
    pending = state.get("pendingInstalls", {}).get(key)
    reported_team = app.get("teamIdentifier") or app.get("teamID")
    reported_id = app.get("applicationIdentifier")
    if reported_team:
        require(reported_team == TEAM, "Installed team identity differs.")
    if reported_id and state.get("applicationIdentifier"):
        require(reported_id == state["applicationIdentifier"], "Installed application identifier differs.")
    if pending and pending["build"] == installed_build(app):
        require(pending["applicationIdentifier"] == state.get("applicationIdentifier"), "Interrupted install identity differs.")
        state["devices"][key] = pending
        state["pendingInstalls"].pop(key)
        save_state(state)
        return
    if not recorded:
        expected = state.get("applicationIdentifier", TEAM + "." + BUNDLE)
        require(reported_team == TEAM and reported_id == expected,
                "Existing app identity is unverified. Preserve it and inspect its signing identity.")
    else:
        require(recorded["applicationIdentifier"] == state.get("applicationIdentifier"),
                "Recorded installation identity differs.")
        require(recorded["build"] == installed_build(app), "Installed version differs from the verified local receipt.")


def validate_app(app, devices, build, version, state):
    info = plistlib.loads((app / "Info.plist").read_bytes())
    require(info["CFBundleIdentifier"] == BUNDLE, "Bundle identifier differs.")
    require(info["CFBundleVersion"] == str(build), "Exported build number differs.")
    require(info["CFBundleShortVersionString"] == version, "Exported release version differs.")
    run(["codesign", "--verify", "--deep", "--strict", str(app)])
    profile = plistlib.loads(run(["security", "cms", "-D", "-i", str(app / "embedded.mobileprovision")]))
    profile_entitlements = profile["Entitlements"]
    require(profile.get("TeamIdentifier") == [TEAM], "Profile belongs to a different team.")
    require(not profile_entitlements.get("get-task-allow"), "Profile is a development profile.")
    require(not profile.get("ProvisionsAllDevices"), "Profile is an enterprise profile.")
    enrolled = set(profile.get("ProvisionedDevices", []))
    require(enrolled and set(devices).issubset(enrolled), "Ad Hoc profile omits an intended registered device.")
    entitlements = plistlib.loads(run(["codesign", "-d", "--entitlements", ":-", str(app)]))
    identifier = entitlements.get("application-identifier")
    require(identifier == profile_entitlements.get("application-identifier"), "Entitlements and profile differ.")
    require(identifier and identifier.endswith("." + BUNDLE), "Explicit application identifier differs.")
    require(entitlements.get("com.apple.developer.team-identifier") == TEAM, "App team differs.")
    groups = entitlements.get("keychain-access-groups", [])
    require(not groups or identifier in groups, "Unexpected Keychain access group.")
    require(not state.get("applicationIdentifier") or state["applicationIdentifier"] == identifier,
            "Application identifier prefix changed.")
    require("keychainGroups" not in state or state["keychainGroups"] == groups, "Keychain access groups changed.")
    require(not entitlements.get("get-task-allow"), "Exported executable permits development debugging.")

    # Verify the actual signing leaf is included in the profile and record its earlier expiry.
    with tempfile.TemporaryDirectory(prefix="nama-cert-") as directory:
        prefix = str(Path(directory) / "cert")
        run(["codesign", "-d", "--extract-certificates=" + prefix, str(app)])
        certificate = Path(prefix + "0")
        require(certificate.read_bytes() in profile["DeveloperCertificates"], "Signing certificate absent from profile.")
        expiry_line = run(["openssl", "x509", "-inform", "DER", "-in", str(certificate), "-noout", "-enddate"]).decode().strip()
        cert_expiry = dt.datetime.strptime(expiry_line.split("=", 1)[1], "%b %d %H:%M:%S %Y %Z")
    profile_expiry = profile["ExpirationDate"].replace(tzinfo=None)
    expiry = min(profile_expiry, cert_expiry)
    require(expiry > dt.datetime.now(dt.timezone.utc).replace(tzinfo=None), "Signing certificate or profile expired.")
    return {"applicationIdentifier": identifier, "keychainGroups": groups,
            "profileExpiresUTC": profile_expiry.isoformat() + "Z", "certificateExpiresUTC": cert_expiry.isoformat() + "Z",
            "renewByUTC": (expiry - dt.timedelta(days=30)).date().isoformat()}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--device", action="append", required=True, help="Paired device name (repeat for iPhone and iPad)")
    parser.add_argument("--build", required=True, type=int, help="Monotonically increasing CFBundleVersion")
    parser.add_argument("--version", default="1.0.0", help="Marketing version")
    parser.add_argument("--export-only", action="store_true", help="Validate/export without installing")
    parser.add_argument("--recover-export", type=Path, help="Validate an existing successful Xcode export inside build/")
    parser.add_argument("--install-exported", action="store_true", help="Install an already validated export of this build")
    parser.add_argument("--profile", help="Installed explicit Ad Hoc provisioning profile UUID for manual signing")
    args = parser.parse_args()
    require(args.build > 0 and re.fullmatch(r"\d+\.\d+\.\d+", args.version), "Invalid build or semantic version.")
    state = json.loads(STATE.read_text()) if STATE.exists() else {"bundle": BUNDLE, "team": TEAM, "devices": {}}
    require(state.get("bundle") == BUNDLE and state.get("team") == TEAM, "Local release identity differs.")
    if args.install_exported:
        require(args.build == state.get("lastExportedBuild") and args.version == state.get("version"),
                "Only the most recent validated export can be installed this way.")
    else:
        require(args.build > state.get("lastExportedBuild", 0), "Build must increase over the last validated export.")
    devices = paired_devices(args.device)
    for device in ([] if args.export_only else args.device):
        udid = device_info(device)
        require(udid == devices[device], "Connected device registration identity differs.")
        app = installed(device)
        verify_installed(app, state, udid)
        require(args.build > installed_build(app) or (args.install_exported and args.build == installed_build(app)),
                "Build must increase over the installed build.")
        devices[device] = udid

    export_dir = ROOT / "dist" / f"{args.version}-{args.build}"
    if args.recover_export:
        require(not args.install_exported and not export_dir.exists(), "Cannot recover over a validated export.")
        staging_export = args.recover_export.resolve()
        require(staging_export.is_relative_to(ROOT / "build") and staging_export.is_dir(),
                "Recovered export must be an existing release directory under build/.")
    elif not args.install_exported:
        (ROOT / "build").mkdir(parents=True, exist_ok=True)
        build_dir = Path(tempfile.mkdtemp(prefix=f"release-{args.build}-", dir=ROOT / "build"))
        archive = build_dir / "Nama.xcarchive"
        staging_export = build_dir / "export"
        require(not export_dir.exists(), "This release export already exists.")
        options = plistlib.loads((ROOT / "ExportOptions.plist").read_bytes())
        options["teamID"] = TEAM
        signing = ["-allowProvisioningUpdates", *apple_key(), "CODE_SIGN_STYLE=Automatic"]
        if args.profile:
            options.update(signingStyle="manual", signingCertificate="Apple Distribution", provisioningProfiles={BUNDLE: args.profile})
            signing = ["CODE_SIGN_STYLE=Manual", "CODE_SIGN_IDENTITY=Apple Distribution", f"PROVISIONING_PROFILE_SPECIFIER={args.profile}"]
        options_path = build_dir / "ExportOptions.plist"
        options_path.write_bytes(plistlib.dumps(options))
        run([str(ROOT / "fetch-vlc.sh")], timeout=650, log=build_dir / "vlc-dependency.log")
        print("Archiving 30nama for the verified developer team.", flush=True)
        run(["xcodebuild", "archive", "-project", str(ROOT / "Nama.xcodeproj"), "-scheme", "Nama",
             "-configuration", "Release", "-destination", "generic/platform=iOS", "-archivePath", str(archive),
             "-derivedDataPath", str(ROOT / "build" / "ReleaseDerivedData"), f"DEVELOPMENT_TEAM={TEAM}",
             f"CURRENT_PROJECT_VERSION={args.build}", f"MARKETING_VERSION={args.version}", *signing],
            timeout=900, log=build_dir / "archive.log")
        print("Exporting Release Testing IPA.", flush=True)
        run(["xcodebuild", "-exportArchive", "-archivePath", str(archive), "-exportOptionsPlist", str(options_path),
             "-exportPath", str(staging_export), *(["-allowProvisioningUpdates", *apple_key()] if not args.profile else [])],
            timeout=900, log=build_dir / "export.log")
    else:
        staging_export = export_dir
    ipas = list(staging_export.glob("*.ipa"))
    require(len(ipas) == 1, "Expected exactly one IPA.")
    with tempfile.TemporaryDirectory(prefix="nama-ipa-") as directory:
        # ditto preserves the bundle's executable modes and signature resources.
        run(["ditto", "-x", "-k", str(ipas[0]), directory], timeout=120)
        apps = list((Path(directory) / "Payload").glob("*.app"))
        require(len(apps) == 1, "Expected exactly one application in the IPA.")
        app = apps[0]
        validated = validate_app(app, devices.values(), args.build, args.version, state)
        if not args.install_exported:
            export_dir.parent.mkdir(parents=True, exist_ok=True)
            staging_export.rename(export_dir)
        state.update(validated, lastExportedBuild=args.build, version=args.version)
        save_state(state)
        print(f"Validated {export_dir / ipas[0].name}")
        print("Profile expires:", state["profileExpiresUTC"])
        print("Distribution certificate expires:", state["certificateExpiresUTC"])
        print("Renew by:", state["renewByUTC"])
        if args.export_only:
            return
        for device, udid in devices.items():
            old = installed(device)
            verify_installed(old, state, udid)
            if installed_build(old) == args.build:
                print(f"Build {args.build} already installed on {device}.")
                continue
            print(f"Installing build {args.build} in place on {device}.", flush=True)
            pending = {"applicationIdentifier": validated["applicationIdentifier"], "build": args.build}
            state.setdefault("pendingInstalls", {})[receipt_key(udid)] = pending
            save_state(state)
            try:
                run(["xcrun", "devicectl", "device", "install", "app", "--device", device,
                     "--timeout", "90", str(app)], timeout=100)
            except (RuntimeError, subprocess.TimeoutExpired):
                print("Install interrupted. Checking installed version.", flush=True)
            current = installed(device)
            require(current and installed_build(current) == args.build,
                    "New version could not be confirmed. Reconnect the device and inspect before retrying.")
            reported_team = current.get("teamIdentifier") or current.get("teamID")
            reported_id = current.get("applicationIdentifier")
            require(not reported_team or reported_team == TEAM, "Installed team differs.")
            require(not reported_id or reported_id == validated["applicationIdentifier"], "Installed application identifier differs.")
            state["devices"][receipt_key(udid)] = pending
            state["pendingInstalls"].pop(receipt_key(udid), None)
            save_state(state)
            print("Installed version confirmed.", flush=True)


if __name__ == "__main__":
    try:
        main()
    except (RuntimeError, subprocess.TimeoutExpired, OSError, KeyError, ValueError) as error:
        # Xcode/device logs remain local; no raw profile or device IDs are printed.
        raise SystemExit(str(error))
