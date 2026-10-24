"""Bounded Sonatype adapter: upload once, inspect status and download; never Publish."""

import base64
import json
import os
import re
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid

from release_model import require


BASE = "https://central.sonatype.com/api/v1/publisher/"
MAX_FILE_BYTES = 32 * 1024 * 1024
MAX_BUNDLE_BYTES = 128 * 1024 * 1024


class PortalError(ValueError):
    """A credential-free transport or service failure."""


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


def normalized_purls(values):
    """Accept Sonatype's parent-POM packaging qualifier without ignoring other qualifiers."""
    result = set()
    for value in values:
        require(isinstance(value, str), "Invalid Portal coordinate")
        if value.endswith("?type=pom") and re.fullmatch(
                r"pkg:maven/com\.smartscity/hyperraft-parent@[0-9]+\.[0-9]+\.[0-9]+\?type=pom", value):
            value = value.removesuffix("?type=pom")
        result.add(value)
    return result


def deployment_id(value):
    require(isinstance(value, str) and str(uuid.UUID(value)) == value, "Invalid deployment ID")
    return value


class PortalClient:
    """Own the ephemeral authorization header and bounded requests to one origin."""

    def __init__(self):
        user, password = os.environ["CENTRAL_USERNAME"], os.environ["CENTRAL_PASSWORD"]
        require(user and password, "Missing Central Environment credentials")
        self._authorization = "Bearer " + base64.b64encode((user + ":" + password).encode()).decode()
        self._opener = urllib.request.build_opener(NoRedirect)

    def _request(self, suffix, method="GET", data=None, content_type=None, maximum=1024 * 1024):
        headers = {"Authorization": self._authorization}
        if content_type:
            headers["Content-Type"] = content_type
        request = urllib.request.Request(BASE + suffix, data=data, headers=headers, method=method)
        try:
            with self._opener.open(request, timeout=90) as response:
                body = response.read(maximum + 1)
                require(0 < len(body) <= maximum, "Empty or oversized Portal response")
                return body
        except urllib.error.HTTPError as error:
            error.close()
            raise PortalError(f"Portal HTTP {error.code}; inspect deployment before retrying upload") from None
        except (urllib.error.URLError, TimeoutError, OSError):
            raise PortalError("Portal transport failed; upload outcome may be unknown") from None

    def upload(self, bundle, name):
        require(0 < bundle.stat().st_size <= MAX_BUNDLE_BYTES, "Invalid bundle size")
        require(re.fullmatch(r"HyperRaft-[A-Za-z0-9.-]+", name) is not None, "Unsafe deployment name")
        boundary = "hyperraft-" + uuid.uuid4().hex
        prefix = (f'--{boundary}\r\nContent-Disposition: form-data; name="bundle"; filename="central-bundle.zip"\r\n'
                  'Content-Type: application/octet-stream\r\n\r\n').encode()
        data = prefix + bundle.read_bytes() + f"\r\n--{boundary}--\r\n".encode()
        query = urllib.parse.urlencode({"name": name, "publishingType": "USER_MANAGED"})
        result = self._request("upload?" + query, "POST", data, "multipart/form-data; boundary=" + boundary)
        return deployment_id(result.decode().strip())

    def status(self, identifier):
        identifier = deployment_id(identifier)
        result = json.loads(self._request("status?id=" + identifier, "POST", b""))
        require(result.get("deploymentId") == identifier, "Portal returned another deployment")
        return result

    def wait_validated(self, identifier, expected_purls, timeout=1800):
        deadline = time.monotonic() + timeout
        while True:
            status = self.status(identifier)
            state = status.get("deploymentState")
            if state == "VALIDATED":
                require(normalized_purls(status.get("purls", [])) == set(expected_purls), "Portal coordinate set mismatch")
                return status
            require(state in ("PENDING", "VALIDATING"), f"Portal state is {state}; stopping before Publish")
            require(time.monotonic() < deadline, "Portal validation timed out; inspect this deployment, do not reupload")
            time.sleep(min(10, max(0, deadline - time.monotonic())))

    def download(self, identifier, relative):
        identifier = deployment_id(identifier)
        require(re.fullmatch(r"com/smartscity/hyperraft-[a-z-]+/[0-9]+\.[0-9]+\.[0-9]+/[A-Za-z0-9._-]+", relative) is not None,
                "Unsafe staged artifact path")
        return self._request(f"deployment/{identifier}/download/{relative}", maximum=MAX_FILE_BYTES)

    def consumer_environment(self):
        return {"CENTRAL_BEARER": self._authorization}
