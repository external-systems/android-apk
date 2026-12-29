"""Put APKs in an MDMesh library through the REST API its console uses.

Run by mdmesh-upload.sh, which passes one JSON object per app: appId,
appName, versionCode, versionName, path. MDMESH_URL, MDMESH_USER and
MDMESH_PASSWORD come from varlock (.env.schema).
"""

import argparse
import hashlib
import http.cookiejar
import json
import os
import sys
import urllib.error
import urllib.request
import uuid


class Api:
    def __init__(self, url, user, password):
        self.url = url.rstrip("/")
        cookies = urllib.request.HTTPCookieProcessor(http.cookiejar.CookieJar())
        self.http = urllib.request.build_opener(cookies)
        # The API takes the upper-case MD5 of the password, as the console sends it.
        digest = hashlib.md5(password.encode()).hexdigest().upper()
        me = self.call("POST", "/public/auth/login", {"login": user, "password": digest})
        if me.get("passwordReset"):
            sys.exit("MDMesh wants a new password: sign in to the console once")

    def send(self, method, path, data, content_type):
        request = urllib.request.Request(f"{self.url}/rest{path}", data=data, method=method)
        if data is not None:
            request.add_header("Content-Type", content_type)
        try:
            with self.http.open(request, timeout=300) as response:
                answer = json.load(response)
        except urllib.error.HTTPError as error:
            sys.exit(f"{method} {path}: HTTP {error.code}")
        except urllib.error.URLError as error:
            sys.exit(f"{method} {path}: {error.reason}")
        except json.JSONDecodeError:
            sys.exit(f"{method} {path}: no JSON came back: the server is down or starting")
        # A refusal is HTTP 200 with status ERROR.
        if answer.get("status") != "OK":
            sys.exit(f"{method} {path}: {answer.get('message') or 'refused'}")
        return answer.get("data")

    def call(self, method, path, body=None):
        data = None if body is None else json.dumps(body).encode()
        return self.send(method, path, data, "application/json")

    def send_file(self, name, content):
        boundary = uuid.uuid4().hex
        head = (
            f"--{boundary}\r\n"
            f'Content-Disposition: form-data; name="file"; filename="{name}"\r\n'
            "Content-Type: application/octet-stream\r\n\r\n"
        )
        body = head.encode() + content + f"\r\n--{boundary}--\r\n".encode()
        return self.send("POST", "/private/web-ui-files", body, f"multipart/form-data; boundary={boundary}")


def library_versions(api, package):
    """The app's id and its versions; None and [] when it is not in the library."""
    rows = api.call("GET", f"/private/applications/search/{package}")
    app = next((row for row in rows if row["pkg"] == package and row.get("type") != "web"), None)
    if app is None:
        return None, []
    return app["id"], api.call("GET", f"/private/applications/{app['id']}/versions")


def find_version(versions, code):
    return next((version for version in versions if version["versionCode"] == code), None)


def upload(api, app):
    """Upload the APK unless this version is there, check it, return its version id."""
    package, code = app["appId"], app["versionCode"]
    with open(app["path"], "rb") as handle:
        content = handle.read()

    app_id, versions = library_versions(api, package)
    present = find_version(versions, code)
    if present is None:
        parsed = api.send_file(os.path.basename(app["path"]), content)
        details = parsed.get("fileDetails") or {}
        if (details.get("pkg"), details.get("versionCode")) != (package, code):
            sys.exit(f"{package}: the server read another package or version from the APK: {details}")
        # One name per version: the server refuses a second file of the same name.
        name = f"{package}-{code}.apk"
        hosted = api.call(
            "POST",
            "/private/web-ui-files/update",
            {"tmpPath": parsed["serverPath"], "fileName": name, "filePath": name, "external": False},
        )
        version = {"version": app["versionName"], "versionCode": code, "url": hosted["url"]}
        if app_id is None:
            api.call("PUT", "/private/applications/android", {"name": app["appName"], "pkg": package, **version})
        else:
            api.call("PUT", "/private/applications/versions", {"applicationId": app_id, **version})
        present = find_version(library_versions(api, package)[1], code)
        if present is None:
            sys.exit(f"{package}: uploaded, but version {code} is not in the library")

    # What a phone will download is what was built.
    with api.http.open(present["url"], timeout=300) as response:
        served = hashlib.sha256(response.read()).hexdigest()
    if served != hashlib.sha256(content).hexdigest():
        sys.exit(f"{package}: {present['url']} is not the APK built here")
    rename(api, package, app["appName"])
    state = "already there" if find_version(versions, code) else "uploaded"
    print(f"{app['appName']} ({package}) {app['versionName']}: {state}, SHA-256 checked")
    return present["id"]


def rename(api, package, name):
    """Give the app the name in the library that it has on the phone."""
    row = api.call("GET", f"/private/applications/{library_versions(api, package)[0]}")
    if row["name"] == name:
        return
    # Without a URL the server saves the app only, not its latest version.
    row = {key: value for key, value in row.items() if key not in ("url", "sha256")}
    api.call("PUT", "/private/applications/android", {**row, "name": name})
    print(f"{package}: renamed from {row['name']} to {name} in the library")


def assign(api, configuration, apps):
    """Point the configuration at these versions.

    A save replaces the whole configuration, so load all of it, change the
    apps' rows, and send it back.
    """
    config = api.call("GET", f"/private/configurations/{configuration}")
    rows = api.call("GET", f"/private/configurations/applications/{configuration}")
    keep = [row for row in rows if row.get("selected")]
    for app, version_id in apps:
        package = app["appId"]
        versions = {version["id"]: version["versionCode"] for version in library_versions(api, package)[1]}
        own = [row for row in rows if row["pkg"] == package and row.get("type") != "web"]
        if not own:
            sys.exit(f"{package}: configuration {configuration} does not offer it")
        row = next((row for row in own if row.get("selected")), None)
        if row is None:
            row = own[0]
            row.update(showIcon=True)
        elif versions.get(row.get("usedVersionId"), 0) > app["versionCode"]:
            sys.exit(f"{package}: configuration {configuration} has a newer version, nothing saved")
        row.update(action=1, remove=False, usedVersionId=version_id)
        # Two rows of one app make the server fail.
        keep = [other for other in keep if other not in own] + [row]
        if config.get("mainAppId") in versions:
            config["mainAppId"] = version_id
    # Left out, the server keeps the extensions it has.
    config.pop("extensions", None)
    config["applications"] = [{key: value for key, value in row.items() if key != "selected"} for row in keep]
    api.call("PUT", "/private/configurations", config)
    print(f"Configuration {configuration} ({config['name']}) now installs them; phones follow in about 10 minutes")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--assign", type=int, metavar="CONFIGURATION")
    parser.add_argument("apps", nargs="+", type=json.loads)
    args = parser.parse_args()

    api = Api(os.environ["MDMESH_URL"], os.environ["MDMESH_USER"], os.environ["MDMESH_PASSWORD"])
    uploaded = [(app, upload(api, app)) for app in args.apps]
    if args.assign is not None:
        assign(api, args.assign, uploaded)


if __name__ == "__main__":
    main()
