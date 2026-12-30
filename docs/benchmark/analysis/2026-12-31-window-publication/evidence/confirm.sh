source gate.sh
sha256sum --quiet -c grade.sha256 v02.lib v02.ok baseline.sha256 aligned.sha256 shared.sha256
if ! test -d grade/lib;then
 mkdir grade/lib
 for f in baseline/*.jar;do
  g="grade/${f##*/}"
  if test -f "$g";then ln "$g" grade/lib;else ln "$f" grade/lib;fi
 done
 chmod a+rX grade grade/lib grade/*.jar
fi
test "$(ls grade/lib/*.jar|wc -l)" = 60
sha256sum grade/lib/*.jar >grade.lib
for id in baseline_41 grade_41 grade_42 baseline_42;do
  arm=${id%_*}
  lib=baseline
  variant=off
  if test "$arm" = grade;then lib=grade/lib;variant=on;fi
  test ! -e "$id"
  free_slot >"$id.host"
  install -d -o nobody -g nogroup -m700 "$id"
  echo "measuring $id $(date -Iseconds)"
  isolated "$PWD/$id" /usr/bin/python3 -B -u ../aligned.py T 8192 "$lib" aligned c1 192 window f 4 "$variant" >"$id.log" 2>&1 || { tail -22 "$id.log";exit 1; }
  cat "$id.log"
  date >>"$id.host";head -1 /proc/pressure/{cpu,io,memory} >>"$id.host"
  sha256sum "$id"/T/* "$id.host" "$id.log" >"$id.ok"
done
