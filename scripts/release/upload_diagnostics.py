"""Allowlisted upload diagnostics; never retain arbitrary Maven output."""

import re


def classify(lines):
    statuses = set()
    categories = set()
    for line in lines:
        for status in re.findall(r"(?i)(?:status(?: code)?[:= ]+|HTTP(?:/\d(?:\.\d)?)?[ :]+)([45][0-9]{2})\b", line):
            statuses.add(int(status))
        if re.search(r"(?i)unauthorized|authentication failed", line):
            categories.add("AUTHENTICATION_REJECTED")
        if re.search(r"(?i)forbidden", line):
            categories.add("ACCESS_REJECTED")
        if re.search(r"(?i)too many requests", line):
            categories.add("RATE_LIMITED")
        if re.search(r"(?i)there are test failures|tests run:.*(?:failures|errors): [1-9]", line):
            categories.add("TEST_FAILURE")
        if re.search(r"(?i)timed out|connection reset|unknownhost|network is unreachable", line):
            categories.add("NETWORK_FAILURE")
    for status, category in ((401, "AUTHENTICATION_REJECTED"), (403, "ACCESS_REJECTED"), (429, "RATE_LIMITED")):
        if status in statuses:
            categories.add(category)
    return {"http_statuses": sorted(statuses), "failure_categories": sorted(categories) or ["UNCLASSIFIED"]}
