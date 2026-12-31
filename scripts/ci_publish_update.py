#!/usr/bin/env python3
"""
Automated CI/CD Release & Bot-Sync Helper for Telegram-Menu-Hub (المكتبة الصوتية).

Key design guarantees:
  - Independent sequential GitHub Release numbering (1 -> v1 / Update 1, 2 -> v2 / Update 2, ...)
    completely decoupled from Android internal versionCode (1) and versionName (1.0).
  - Never increments on failed builds (reads published GitHub Releases + tags + Firestore).
  - Verifies APK existence, apksigner certificate validity, fixed keystore SHA-256 match,
    unchanged package name / versionCode / versionName before any Release is created.
  - Verifies the uploaded GitHub Release direct APK URL is live over HTTPS before updating
    Firestore `bot/data.app_update` (equivalent to `/set_update <N> <APK_URL>`) and notifying admin.
"""

import argparse
import base64
import glob
import json
import os
import re
import shutil
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from datetime import datetime, timezone
from typing import Dict, Iterable, List, Optional, Set, Tuple

DEFAULT_FIRESTORE_DB_ID = "ai-studio-android-telegram-1109e378-51a9-4809-a291-7390e7ec5e3f"
DEFAULT_PACKAGE_NAME = "com.aistudio.telegrammenuhub.qwrtxz"
DEFAULT_ANDROID_VERSION_CODE = "1"
DEFAULT_ANDROID_VERSION_NAME = "1.0"
RELEASE_TAG_RE = re.compile(r"^v(\d+)$")


def normalize_sha256(raw: str) -> str:
    return re.sub(r"[^0-9A-Fa-f]", "", raw or "").upper()


def parse_release_tags(tags: Iterable[str]) -> Tuple[int, Set[str]]:
    highest = 0
    existing: Set[str] = set()
    for tag in tags:
        cleaned = (tag or "").strip()
        if not cleaned:
            continue
        existing.add(cleaned)
        match = RELEASE_TAG_RE.match(cleaned)
        if match:
            num = int(match.group(1))
            if num > highest:
                highest = num
    return highest, existing


def compute_next_release(
    published_release_tags: Iterable[str],
    git_tags: Iterable[str] = (),
    firestore_release_number: int = 0,
    custom_notes: str = "",
) -> Dict[str, str]:
    """
    Computes the next independent sequential GitHub Release metadata:
      1 -> tag 'v1', title 'Update 1', notes 'Application Update 1'
      2 -> tag 'v2', title 'Update 2', notes 'Application Update 2'
      ...
    Ensures tags are never duplicated or reused.
    """
    all_tags: List[str] = list(published_release_tags) + list(git_tags)
    highest_tag_num, existing_tags = parse_release_tags(all_tags)
    current_max = max(0, highest_tag_num, int(firestore_release_number or 0))
    next_num = current_max + 1

    release_tag = f"v{next_num}"
    if release_tag in existing_tags:
        raise ValueError(f"Release tag '{release_tag}' already exists. Refusing duplicate release.")

    release_title = f"Update {next_num}"
    default_notes = f"Application Update {next_num}"
    cleaned_custom = " ".join((custom_notes or "").split()).strip()
    release_notes = f"{default_notes} — {cleaned_custom}"[:400] if cleaned_custom else default_notes

    return {
        "release_number": str(next_num),
        "release_tag": release_tag,
        "release_title": release_title,
        "release_notes": release_notes,
        "apk_name": f"audio-library-{release_tag}.apk",
    }


def validate_direct_apk_url(url: str) -> str:
    cleaned = (url or "").strip()
    parsed = urllib.parse.urlparse(cleaned)
    if parsed.scheme != "https" or not parsed.netloc:
        raise ValueError("Download URL must be a valid https:// URL.")
    path_lower = parsed.path.lower()
    if "/releases/tag/" in path_lower:
        raise ValueError("Download URL must be a direct APK asset link, not a GitHub Release HTML page.")
    if not path_lower.endswith(".apk"):
        raise ValueError("Download URL must point directly to an .apk file.")
    return cleaned


def extract_apksigner_sha256(apksigner_stdout: str) -> str:
    for line in apksigner_stdout.splitlines():
        if "SHA-256 digest:" in line:
            digest = line.split("SHA-256 digest:", 1)[1].strip()
            normalized = normalize_sha256(digest)
            if len(normalized) == 64:
                return normalized
    raise ValueError("Could not extract 64-char SHA-256 digest from apksigner output.")


def extract_keytool_sha256(keytool_stdout: str) -> str:
    for line in keytool_stdout.splitlines():
        if "SHA256:" in line:
            digest = line.split("SHA256:", 1)[1].strip()
            normalized = normalize_sha256(digest)
            if len(normalized) == 64:
                return normalized
    raise ValueError("Could not extract 64-char SHA-256 digest from keytool output.")


def parse_aapt2_badging(badging_stdout: str) -> Dict[str, str]:
    result: Dict[str, str] = {}
    for line in badging_stdout.splitlines():
        if line.startswith("package:"):
            pkg_match = re.search(r"name='([^']+)'", line)
            ver_code_match = re.search(r"versionCode='([^']+)'", line)
            ver_name_match = re.search(r"versionName='([^']+)'", line)
            if pkg_match:
                result["package_name"] = pkg_match.group(1)
            if ver_code_match:
                result["version_code"] = ver_code_match.group(1)
            if ver_name_match:
                result["version_name"] = ver_name_match.group(1)
            break
    return result


def load_firebase_service_account(raw_env: str) -> dict:
    cleaned = (raw_env or "").strip()
    if not cleaned:
        raise ValueError("FIREBASE_KEY_JSON is empty.")
    try:
        data = json.loads(cleaned)
    except json.JSONDecodeError:
        try:
            decoded = base64.b64decode(cleaned).decode("utf-8")
            data = json.loads(decoded)
        except Exception as exc:
            raise ValueError("FIREBASE_KEY_JSON is neither valid JSON nor base64-encoded JSON.") from exc

    if not isinstance(data, dict) or data.get("type") != "service_account" or not data.get("private_key"):
        raise ValueError(
            "FIREBASE_KEY_JSON is not a Firebase Service Account JSON (missing type='service_account' or private_key)."
        )
    return data


def init_firestore_client(service_account_json: str, database_id: str):
    import firebase_admin
    from firebase_admin import credentials, firestore

    sa_dict = load_firebase_service_account(service_account_json)
    if not firebase_admin._apps:
        cred = credentials.Certificate(sa_dict)
        firebase_admin.initialize_app(cred)

    db_id = (database_id or DEFAULT_FIRESTORE_DB_ID).strip()
    if db_id and db_id != "(default)":
        return firestore.client(database_id=db_id)
    return firestore.client()


def read_firestore_latest_release_number(service_account_json: str, database_id: str) -> int:
    if not (service_account_json or "").strip():
        return 0
    try:
        db = init_firestore_client(service_account_json, database_id)
        doc = db.collection("bot").document("data").get()
        if not doc.exists:
            return 0
        app_update = (doc.to_dict() or {}).get("app_update") or {}
        raw_num = app_update.get("release_number") or app_update.get("latest_version_code") or 0
        return int(raw_num) if str(raw_num).isdigit() else 0
    except Exception as exc:
        print(f"::warning::Could not read current release_number from Firestore: {exc}")
        return 0


def list_published_github_release_tags(repo: str = "") -> List[str]:
    if not shutil.which("gh") or not os.environ.get("GH_TOKEN"):
        return []
    cmd = ["gh", "release", "list", "--limit", "1000", "--json", "tagName,isDraft"]
    if repo:
        cmd.extend(["--repo", repo])
    res = subprocess.run(
        cmd,
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
        text=True,
    )
    if res.returncode != 0:
        print(f"::warning::gh release list failed ({res.stderr.strip()}); falling back to git tags.")
        return []
    try:
        releases = json.loads(res.stdout or "[]")
        return [
            r.get("tagName", "").strip()
            for r in releases
            if isinstance(r, dict) and not r.get("isDraft", False) and r.get("tagName")
        ]
    except Exception as exc:
        print(f"::warning::Could not parse gh release list output: {exc}")
        return []


def find_android_build_tool(tool_name: str) -> Optional[str]:
    direct = shutil.which(tool_name)
    if direct:
        return direct
    sdk_roots = [
        os.environ.get("ANDROID_HOME", ""),
        os.environ.get("ANDROID_SDK_ROOT", ""),
        "/usr/local/lib/android/sdk",
    ]
    candidates = []
    for root in sdk_roots:
        if not root:
            continue
        candidates.extend(glob.glob(os.path.join(root, "build-tools", "*", tool_name)))
    candidates = [p for p in candidates if os.path.isfile(p) and os.access(p, os.X_OK)]
    if not candidates:
        return None
    candidates.sort(reverse=True)
    return candidates[0]


def write_github_outputs(output_path: Optional[str], values: Dict[str, str]) -> None:
    if not output_path:
        return
    with open(output_path, "a", encoding="utf-8") as fh:
        for key, value in values.items():
            safe_val = str(value).replace("\r", " ").replace("\n", " ").strip()
            fh.write(f"{key}={safe_val}\n")


def verify_apk_download_url_live(url: str, attempts: int = 5, delay_seconds: float = 3.0) -> int:
    """
    Confirms the uploaded GitHub Release APK direct URL is reachable over HTTPS
    and returns a real APK/ZIP payload (not an HTML page or 404).
    """
    last_error = "unknown error"
    headers = {"User-Agent": "Telegram-Menu-Hub-CI-Verifier/2.0"}
    for attempt in range(1, attempts + 1):
        try:
            range_headers = dict(headers)
            range_headers["Range"] = "bytes=0-63"
            req = urllib.request.Request(url, method="GET", headers=range_headers)
            with urllib.request.urlopen(req, timeout=20) as resp:
                status = getattr(resp, "status", 200)
                chunk = resp.read(64)
                content_range = resp.headers.get("Content-Range", "")
                total_size = 0
                if "/" in content_range:
                    tail = content_range.rsplit("/", 1)[1].strip()
                    if tail.isdigit():
                        total_size = int(tail)
                if total_size == 0:
                    cl = resp.headers.get("Content-Length", "0")
                    if cl.isdigit():
                        total_size = int(cl)

                is_zip_magic = len(chunk) >= 4 and chunk[:2] == b"PK"
                if status in (200, 206) and is_zip_magic and (total_size >= 100_000 or total_size == 0):
                    return total_size or len(chunk)
                last_error = f"status={status}, zip_magic={is_zip_magic}, size={total_size}"
        except Exception as exc:
            last_error = str(exc)

        if attempt < attempts:
            time.sleep(delay_seconds)

    raise RuntimeError(f"Direct APK URL verification failed after {attempts} attempts ({last_error}).")


def send_telegram_admin_notification(
    bot_token: str,
    admin_chat_id: str,
    release_number: int,
    release_tag: str,
    release_title: str,
    download_url: str,
    release_notes: str,
    published_at: str,
    signing_sha256: str,
) -> bool:
    token = (bot_token or "").strip()
    chat_id = (admin_chat_id or "").strip()
    if not token or token == "YOUR_TELEGRAM_BOT_TOKEN" or not chat_id or not chat_id.lstrip("-").isdigit():
        print("Skipping Telegram admin notification (BOT_TOKEN or PRIMARY_ADMIN not configured).")
        return False

    lines = [
        f"🚀 تم نشر تحديث جديد للتطبيق تلقائياً: {release_title} ({release_tag})",
        f"🔢 رقم النشر: {release_number}",
        f"🔗 رابط تحميل APK المباشر:\n{download_url}",
        f"📝 ملاحظات الإصدار:\n{release_notes}",
        f"🕒 تاريخ النشر: {published_at}",
    ]
    if signing_sha256:
        lines.append(f"🔐 بصمة التوقيع (SHA-256): {signing_sha256[:16]}...")
    lines.append("✅ تم تحديث بيانات البوت في Firestore (bot/data.app_update) وإرسال الإشعار للمستخدمين.")

    payload = json.dumps({
        "chat_id": int(chat_id),
        "text": "\n\n".join(lines),
        "disable_web_page_preview": True,
    }).encode("utf-8")

    api_url = f"https://api.telegram.org/bot{token}/sendMessage"
    req = urllib.request.Request(
        api_url,
        data=payload,
        headers={"Content-Type": "application/json"},
        method="POST",
    )
    try:
        with urllib.request.urlopen(req, timeout=20) as resp:
            body = json.loads(resp.read().decode("utf-8", errors="replace"))
            if body.get("ok"):
                print("Sent Telegram release confirmation to PRIMARY_ADMIN.")
                return True
            print(f"::warning::Telegram API returned ok=false: {body.get('description', 'unknown error')}")
            return False
    except urllib.error.HTTPError as http_err:
        # Never log api_url because it embeds BOT_TOKEN
        print(f"::warning::Telegram notification HTTP error: status={http_err.code}")
        return False
    except Exception as exc:
        safe_msg = str(exc).replace(token, "***")
        print(f"::warning::Telegram notification failed: {safe_msg}")
        return False


def cmd_preflight(args: argparse.Namespace) -> int:
    # 1. Validate FIREBASE_KEY_JSON before creating any GitHub Release
    sa_raw = os.environ.get("FIREBASE_KEY_JSON", "").strip()
    if not sa_raw:
        print(
            "::error::Missing GitHub Secret 'FIREBASE_KEY_JSON'. "
            "Add your Firebase Service Account JSON (firebase_key.json) to GitHub Secrets before publishing."
        )
        return 1
    sa = load_firebase_service_account(sa_raw)
    print(f"Preflight OK: FIREBASE_KEY_JSON is valid for project '{sa.get('project_id', 'unknown')}'.")

    # 2. Verify target release repository is PUBLIC so Android users can download APKs without GitHub login
    target_repo = (args.repo or os.environ.get("GITHUB_REPOSITORY", "")).strip()
    if target_repo and shutil.which("gh") and os.environ.get("GH_TOKEN"):
        res = subprocess.run(
            ["gh", "api", f"repos/{target_repo}", "--jq", ".private"],
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
            text=True,
        )
        if res.returncode == 0:
            is_private = res.stdout.strip().lower() == "true"
            if is_private:
                print(
                    f"::error::Target release repository '{target_repo}' is PRIVATE! "
                    "GitHub returns HTTP 404 for unauthenticated APK downloads from private repositories, "
                    "so Android users cannot download the update. "
                    "Fix: Either (A) create a Public repo for APK releases only and set GitHub Secrets "
                    "RELEASE_REPO + RELEASE_REPO_TOKEN, OR (B) make this repository Public."
                )
                return 1
            print(f"Preflight OK: Target release repository '{target_repo}' is public and downloadable.")
        else:
            print(f"::warning::Could not check visibility of '{target_repo}' ({res.stderr.strip()}).")
    return 0


def cmd_next_release(args: argparse.Namespace) -> int:
    target_repo = (args.repo or "").strip()
    published_tags = list_published_github_release_tags(repo=target_repo)
    git_tags: List[str] = []
    # Only mix local git tags when releasing to the same repository
    if not target_repo or target_repo == os.environ.get("GITHUB_REPOSITORY", "").strip():
        git_res = subprocess.run(
            ["git", "tag", "--list", "v*"],
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
            text=True,
            check=True,
        )
        git_tags = [line.strip() for line in git_res.stdout.splitlines() if line.strip()]
    firestore_num = read_firestore_latest_release_number(
        os.environ.get("FIREBASE_KEY_JSON", ""),
        os.environ.get("FIRESTORE_DATABASE_ID", DEFAULT_FIRESTORE_DB_ID),
    )

    info = compute_next_release(
        published_release_tags=published_tags,
        git_tags=git_tags,
        firestore_release_number=firestore_num,
        custom_notes=args.custom_notes,
    )

    print(
        f"Next independent GitHub Release: #{info['release_number']} "
        f"(tag={info['release_tag']}, title='{info['release_title']}', "
        f"published_releases={len(published_tags)}, git_tags={len(git_tags)}, firestore={firestore_num})"
    )
    write_github_outputs(args.github_output, info)
    return 0


def cmd_verify_apk(args: argparse.Namespace) -> int:
    apk_path = args.apk
    if not os.path.isfile(apk_path):
        print(f"::error::APK file not found at '{apk_path}'.")
        return 1
    apk_size = os.path.getsize(apk_path)
    if apk_size < 100_000:
        print(f"::error::APK file is unexpectedly small ({apk_size} bytes).")
        return 1

    apksigner = find_android_build_tool("apksigner")
    if not apksigner:
        print("::error::Android build-tools 'apksigner' not found on runner.")
        return 1

    sign_res = subprocess.run(
        [apksigner, "verify", "--print-certs", apk_path],
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
        text=True,
    )
    if sign_res.returncode != 0:
        print(f"::error::APK signature verification failed:\n{sign_res.stderr or sign_res.stdout}")
        return 1

    apk_sha256 = extract_apksigner_sha256(sign_res.stdout)
    print(f"Verified APK signature successfully. SHA-256: {apk_sha256}")

    if args.expected_keystore and os.path.isfile(args.expected_keystore):
        kt_res = subprocess.run(
            [
                "keytool", "-list", "-v",
                "-keystore", args.expected_keystore,
                "-storepass", args.keystore_pass,
                "-alias", args.keystore_alias,
            ],
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
            text=True,
        )
        if kt_res.returncode != 0:
            print("::error::Could not inspect expected signing keystore with keytool.")
            return 1
        expected_sha256 = extract_keytool_sha256(kt_res.stdout)
        if apk_sha256 != expected_sha256:
            print(
                f"::error::APK signing certificate mismatch! Expected {expected_sha256}, got {apk_sha256}."
            )
            return 1
        print("Confirmed APK signing certificate matches the fixed project keystore.")

    aapt2 = find_android_build_tool("aapt2")
    if not aapt2:
        print("::error::Android build-tools 'aapt2' not found on runner.")
        return 1

    badging_res = subprocess.run(
        [aapt2, "dump", "badging", apk_path],
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
        text=True,
    )
    if badging_res.returncode != 0:
        print(f"::error::aapt2 dump badging failed: {badging_res.stderr}")
        return 1

    meta = parse_aapt2_badging(badging_res.stdout)
    pkg = meta.get("package_name", "")
    vcode = meta.get("version_code", "")
    vname = meta.get("version_name", "")

    if pkg != args.expected_package:
        print(f"::error::APK applicationId mismatch! Expected '{args.expected_package}', got '{pkg}'.")
        return 1
    if vcode != str(args.expected_version_code):
        print(
            f"::error::Android versionCode was altered! Expected '{args.expected_version_code}', got '{vcode}'."
        )
        return 1
    if vname != str(args.expected_version_name):
        print(
            f"::error::Android versionName was altered! Expected '{args.expected_version_name}', got '{vname}'."
        )
        return 1

    print(
        f"Verified unchanged Android APK metadata: package={pkg}, "
        f"versionCode={vcode}, versionName={vname}, size={apk_size} bytes"
    )
    write_github_outputs(
        args.github_output,
        {
            "signing_sha256": apk_sha256,
            "apk_size_bytes": str(apk_size),
        },
    )
    return 0


def cmd_publish_update(args: argparse.Namespace) -> int:
    release_number = int(args.release_number)
    if release_number <= 0:
        print("::error::release-number must be positive.")
        return 1

    download_url = validate_direct_apk_url(args.download_url)
    signing_sha256 = normalize_sha256(args.signing_sha256 or "")
    release_tag = (args.release_tag or f"v{release_number}").strip()
    release_title = (args.release_title or f"Update {release_number}").strip()
    release_notes = (args.release_notes or f"Application Update {release_number}").strip()[:500]
    now_dt = datetime.now(timezone.utc)
    published_at = (args.published_at or "").strip() or now_dt.isoformat().replace("+00:00", "Z")
    published_at_ms = int(now_dt.timestamp() * 1000)

    # 1. Verify the uploaded GitHub Release direct APK URL is genuinely downloadable before updating bot/Firestore
    print(f"Verifying direct GitHub Release APK download URL: {download_url}")
    verified_size = verify_apk_download_url_live(download_url)
    print(f"Confirmed direct APK URL is live and valid (size={verified_size} bytes).")

    # 2. Update Firestore bot/data.app_update (equivalent to /set_update <release_number> <APK_URL>)
    sa_json = os.environ.get("FIREBASE_KEY_JSON", "").strip()
    db_id = os.environ.get("FIRESTORE_DATABASE_ID", DEFAULT_FIRESTORE_DB_ID).strip() or DEFAULT_FIRESTORE_DB_ID
    if not sa_json:
        print(
            "::error::FIREBASE_KEY_JSON secret is missing! Cannot sync update to bot Firestore (bot/data.app_update)."
        )
        return 1

    db = init_firestore_client(sa_json, db_id)
    doc_ref = db.collection("bot").document("data")
    snapshot = doc_ref.get()
    if snapshot.exists and not args.force:
        existing_update = (snapshot.to_dict() or {}).get("app_update") or {}
        existing_num = int(existing_update.get("release_number") or existing_update.get("latest_version_code") or 0)
        if existing_num >= release_number:
            print(
                f"::error::Firestore already has release #{existing_num} (>= #{release_number}). "
                "Refusing duplicate or downgrade publish."
            )
            return 1

    payload = {
        "release_number": release_number,
        "release_tag": release_tag,
        "release_title": release_title,
        "latest_version_code": release_number,
        "latest_version_name": release_title,
        "download_url": download_url,
        "release_notes": release_notes,
        "published_at": published_at,
        "published_at_ms": published_at_ms,
        "updated_at": published_at,
    }
    if signing_sha256:
        payload["signing_sha256"] = signing_sha256

    doc_ref.set({"app_update": payload}, merge=True)
    print(
        f"Updated Firestore '{db_id}' document 'bot/data' with app_update "
        f"(release=#{release_number}, tag={release_tag}, title='{release_title}')."
    )

    # 3. Notify PRIMARY_ADMIN on Telegram via Bot API (without exposing BOT_TOKEN)
    send_telegram_admin_notification(
        bot_token=os.environ.get("BOT_TOKEN", ""),
        admin_chat_id=os.environ.get("PRIMARY_ADMIN", ""),
        release_number=release_number,
        release_tag=release_tag,
        release_title=release_title,
        download_url=download_url,
        release_notes=release_notes,
        published_at=published_at,
        signing_sha256=signing_sha256,
    )
    return 0


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(description="Telegram-Menu-Hub Independent Release CI/CD Helper")
    sub = parser.add_subparsers(dest="command", required=True)

    p_pre = sub.add_parser("preflight", help="Verify FIREBASE_KEY_JSON and public release repo before creating Release")
    p_pre.add_argument("--repo", type=str, default="")
    p_pre.set_defaults(func=cmd_preflight)

    p_next = sub.add_parser("next-release", help="Compute next independent GitHub Release number (v1, v2, ...)")
    p_next.add_argument("--repo", type=str, default="")
    p_next.add_argument("--custom-notes", type=str, default="")
    p_next.add_argument("--github-output", type=str, default=os.environ.get("GITHUB_OUTPUT", ""))
    p_next.set_defaults(func=cmd_next_release)

    p_verify = sub.add_parser("verify-apk", help="Verify APK signature and unchanged Android versionCode/versionName")
    p_verify.add_argument("--apk", required=True)
    p_verify.add_argument("--expected-package", default=DEFAULT_PACKAGE_NAME)
    p_verify.add_argument("--expected-version-code", default=DEFAULT_ANDROID_VERSION_CODE)
    p_verify.add_argument("--expected-version-name", default=DEFAULT_ANDROID_VERSION_NAME)
    p_verify.add_argument("--expected-keystore", default="")
    p_verify.add_argument("--keystore-alias", default="androiddebugkey")
    p_verify.add_argument("--keystore-pass", default="android")
    p_verify.add_argument("--github-output", type=str, default=os.environ.get("GITHUB_OUTPUT", ""))
    p_verify.set_defaults(func=cmd_verify_apk)

    p_pub = sub.add_parser("publish-update", help="Verify live APK URL, update Firestore bot/data, and notify bot admin")
    p_pub.add_argument("--release-number", type=int, required=True)
    p_pub.add_argument("--release-tag", required=True)
    p_pub.add_argument("--release-title", required=True)
    p_pub.add_argument("--download-url", required=True)
    p_pub.add_argument("--release-notes", default="")
    p_pub.add_argument("--published-at", default="")
    p_pub.add_argument("--signing-sha256", default="")
    p_pub.add_argument("--force", action="store_true")
    p_pub.set_defaults(func=cmd_publish_update)

    return parser


def main(argv=None) -> int:
    parser = build_parser()
    args = parser.parse_args(argv)
    try:
        return args.func(args)
    except Exception as exc:
        print(f"::error::{exc}")
        return 1


if __name__ == "__main__":
    sys.exit(main())
