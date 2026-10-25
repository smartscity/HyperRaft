#!/usr/bin/env python3
"""Compile the opt-in agent separately; never rebuild or replace baseline jars."""
import argparse
import json
import hashlib
import subprocess
from pathlib import Path

parser = argparse.ArgumentParser()
parser.add_argument("--jdk", type=Path, required=True)
parser.add_argument("--byte-buddy", type=Path, required=True)
parser.add_argument("--output", type=Path, required=True)
args = parser.parse_args()
source = Path(__file__).resolve().parent
out = args.output.resolve()
out.mkdir(parents=True, exist_ok=True)
classes = out / "classes"
classes.mkdir(exist_ok=True)
subprocess.run([str(args.jdk / "bin/javac"), "-cp", str(args.byte_buddy), "-d", str(classes),
                str(source / "Trace.java"), str(source / "Agent.java")], check=True)
subprocess.run([str(args.jdk / "bin/jar"), "cf", str(out / "trace-helper.jar"), "-C", str(classes),
                "diagnostic/Trace.class", "-C", str(classes), "diagnostic/Trace$Span.class"], check=True)
manifest = out / "MANIFEST.MF"
manifest.write_text("Manifest-Version: 1.0\nPremain-Class: diagnostic.Agent\n"
                    "Can-Retransform-Classes: true\nClass-Path: " + args.byte_buddy.resolve().as_uri() + "\n\n")
subprocess.run([str(args.jdk / "bin/jar"), "cfm", str(out / "agent.jar"), str(manifest),
                "-C", str(classes), "diagnostic/Agent.class", "-C", str(classes), "diagnostic/Agent$SpanAdvice.class",
                "-C", str(classes), "diagnostic/Agent$VoidAdvice.class"], check=True)
(out / "manifest.json").write_text(json.dumps({"jdk": str(args.jdk), "byteBuddy": str(args.byte_buddy),
    "sha256": {str(p.name): hashlib.sha256(p.read_bytes()).hexdigest()
               for p in [source / "Trace.java", source / "Agent.java", args.byte_buddy,
                         out / "agent.jar", out / "trace-helper.jar"]}}, indent=2))
print(out / "agent.jar")
