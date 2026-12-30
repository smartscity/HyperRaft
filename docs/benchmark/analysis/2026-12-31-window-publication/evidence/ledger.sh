source gate.sh
chmod -R a+rX ledger
sha256sum --quiet -c setup.sha256 baseline.sha256 common.sha256 aligned.sha256
for name in "$@"; do
 id="ledger_$name"
 sha256sum --quiet -c "$id.sha256"
 if test -e "$id.ok";then sha256sum --quiet -c "$id.ok";continue;fi
 lib=baseline;variant=off
 if test "$name" != baseline;then sha256sum --quiet -c "$name.ok" "$name.lib";lib="$name/lib";variant=on;fi
 test ! -e "$id"
 free_slot >"$id.host"
 install -d -o nobody -g nogroup -m700 "$id"
 echo "trace $name $(date -Iseconds)"
 isolated "$PWD/$id" /usr/bin/python3 -B -u ../aligned.py T 8192 "$lib" "ledger/$name" c1 192 window f 4 "$variant" >"$id.log" 2>&1 || { tail -24 "$id.log";exit 1; }
 cat "$id.log"
 sha256sum "$id"/T/* "$id.host" "$id.log" >"$id.ok"
done
