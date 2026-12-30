set -euo pipefail
v=$1
cp="$v/*:baseline/*:two:cases:deps/*"
mkdir -p boundary/"$v"
nice -n 16 javac -J-XX:ActiveProcessorCount=1 --release 21 -g -parameters -proc:none -cp "$cp" -d boundary/"$v" boundary/Flight*.java
nice -n 16 java -ea -Xmx256m -XX:ActiveProcessorCount=1 -XX:TieredStopAtLevel=1 $(cat retained.txt) -Dhyperraft.experimental.windowPublication=true -cp "boundary/$v:$cp" RunSelected io.hyperraft.runtime.replica.FlightLeaderTest 'io.hyperraft.runtime.replica.FlightFollowerTest#lateOrQueuedTriple(int,int,java.nio.file.Path)' >boundary/"$v".log 2>&1 || { tail -48 boundary/"$v".log;exit 1; }
shasum -a256 boundary/Flight*.java boundary/"$v".log "$v/input.sha256" >boundary/"$v".ok
tail -14 boundary/"$v".log
