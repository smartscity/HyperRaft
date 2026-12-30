source gate.sh
export LC_ALL=C
test "$(tail -1 setup.log)" = stage-ok
sha256sum --quiet -c setup.sha256 baseline.sha256 cases.sha256 deps.sha256 two.sha256 common.sha256 shared.sha256
cmp shared.sha256 expected.sha256
sha256sum --quiet -c aligned.sha256
validate() {
 local v=$1
 if test "$v" = baseline;then return;fi
 sha256sum --quiet -c "$v/input.sha256"
 if test -e "$v.ok";then sha256sum --quiet -c "$v.ok";return;fi
 chmod 755 "$v"
 chmod a+r "$v"/*.jar "$v"/*.cases
 if ! test -d "$v/lib";then
   mkdir "$v/lib"
   for f in baseline/*.jar;do
       a="$v/${f##*/}"
       if test -f "$a";then ln "$a" "$v/lib";else ln "$f" "$v/lib";fi
   done
 fi
 test "$(ls "$v"/lib/*.jar|wc -l)" = 60
 sha256sum "$v"/lib/*.jar >"$v.lib"
 free_slot >"$v.host"
 local tmp="$v/tests" cp="$PWD/two:$PWD/cases:$PWD/$v/lib/*:$PWD/deps/*"
 install -d -m700 -o nobody -g nogroup "$tmp"
 echo "checking $v $(date -Iseconds)"
 local split='(PairedAcknowledgementTest|LeaderLookaheadTest|LeaderWritePipelineTest)$'
 test ! -e "$v.log"
  isolated "$PWD/$tmp" java -ea -XX:TieredStopAtLevel=1 -XX:ActiveProcessorCount=2 -Xmx384m -Djava.io.tmpdir="$PWD/$tmp" --add-exports=java.base/jdk.internal.misc=ALL-UNNAMED --add-opens=java.base/sun.nio.ch=ALL-UNNAMED $(cat retained.txt) -Dhyperraft.experimental.windowPublication=true -Dhyperraft.test.classpath="$cp" -cp "$cp" RunSelected $(grep -Ev "$split" "$v/selected.cases") >"$v.log" 2>&1 || { tail -22 "$v.log";return 1; }
 if grep -Eq "$split" "$v/selected.cases";then
    tmp="$v/standard"
    install -d -m700 -o nobody -g nogroup "$tmp"
     isolated "$PWD/$tmp" java -ea -XX:TieredStopAtLevel=1 -XX:ActiveProcessorCount=2 -Xmx384m -Djava.io.tmpdir="$PWD/$tmp" --add-exports=java.base/jdk.internal.misc=ALL-UNNAMED --add-opens=java.base/sun.nio.ch=ALL-UNNAMED -Dhyperraft.test.classpath="$cp" -cp "$cp" RunSelected $(grep -E "$split" "$v/selected.cases") >>"$v.log" 2>&1 || { tail -22 "$v.log";return 1; }
 fi
 grep 'tests successful' "$v.log"
 sha256sum "$v.log" "$v.host" "$v.lib" "$v/input.sha256" >"$v.ok"
}
measure() {
 local slots=4 variant=on
 local id=$1 v=${1%_*} lib=baseline engine=T mode=window flags=f
 if test "$v" = jraft;then engine=J;mode=jraft;flags=j;v=baseline;fi
 if test "$v" = baseline;then variant=off;fi
 case "$id" in *_1?) slots=2;; esac
 if test "$v" != baseline;then
   sha256sum --quiet -c "$v.ok" "$v.lib"
   lib="$v/lib"
 fi
 if test -e "$id.ok";then sha256sum --quiet -c "$id.ok";return;fi
 test ! -e "$id"
 sha256sum --quiet -c common.sha256 shared.sha256 baseline.sha256
 free_slot >"$id.host"
 install -d -o nobody -g nogroup -m700 "$id"
 echo "measuring $id $(date -Iseconds)"
 isolated "$PWD/$id" /usr/bin/python3 -B -u ../aligned.py "$engine" 8192 "$lib" aligned c1 192 "$mode" "$flags" "$slots" "$variant" >"$id.log" 2>&1 || { tail -20 "$id.log";return 1; }
 cat "$id.log"
 date >>"$id.host";head -1 /proc/pressure/{cpu,io,memory} >>"$id.host"
 sha256sum "$id"/"$engine"/* "$id.host" "$id.log" >"$id.ok"
}
for arg in "$@";do
 case "$arg" in
    *_*) measure "$arg";;
    *) validate "$arg";;
 esac
done
