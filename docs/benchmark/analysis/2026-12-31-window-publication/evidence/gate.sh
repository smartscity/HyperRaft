source guard.sh
# A deployment or build vetoes even a quiet host. Do not inspect command lines.
free_slot() {
 local before
 for step in {1..4}; do
   quiet || return 2
   before=$(ps -eo comm=|awk '$1 ~ /^(javac|mvn|gradle|buildkitd|docker|buildctl|npm|pnpm|esbuild|vite)$/ {a++} $1=="java" {j++} END{print a+0,j+0}')
   echo "compilers and JVM count $before"
   if test "$before" = '0 3' && awk '/^MemAvailable:/ {exit !($2>4600000)}' /proc/meminfo;then return 0;fi
   sleep 12
 done
 return 3
}
