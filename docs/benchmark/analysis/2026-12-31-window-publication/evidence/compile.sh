set -eu
for v in "$@";do
 test -d "$v";test ! -e "$v/input.sha256"
 git -C "$sourceRoot" apply --check "$PWD/$v/change.patch"
 mkdir "$v/classes"
 nice -n 16 javac -J-XX:ActiveProcessorCount=1 -J-Xmx164m --release 21 -g -parameters -processorpath deps/lombok-1.18.48.jar -classpath 'baseline/*:deps/*' -d "$v/classes" "$v"/*.java
 python3 -B rejar.py "$v"
 shasum -a 256 "$v"/*.java "$v"/change.patch "$v"/*.jar "$v"/selected.cases >"$v/input.sha256"
 grep 'jar$' "$v/input.sha256"
done
