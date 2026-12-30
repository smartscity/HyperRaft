set -euo pipefail
quiet() {
  local good=0
  for i in {1..26}; do
    if awk 'NR==1{split($2,a,"=");exit !(a[2]+0<3)}' /proc/pressure/cpu &&
       awk 'NR==1{split($2,a,"=");exit !(a[2]+0<1)}' /proc/pressure/io &&
       awk 'NR==1{exit !($1<2.5)}' /proc/loadavg &&
       test "$(df -Pk .|awk 'NR==2{print $4}')" -gt 2097152; then
       good=$((good+1))
    else good=0; fi
    if test "$good" -ge 2;then
       date;uptime;head -1 /proc/pressure/{cpu,io,memory}
       return 0
    fi
    sleep 5
  done
  echo "no quiet slot";return 2
}
isolated() {
  local root=$1
  shift
  systemd-run --quiet --wait --pipe --collect --property=PrivateNetwork=yes --property=MemoryMax=3G --property=AllowedCPUs=0,2 --property=Nice=10 --property=IOSchedulingClass=idle --property=LimitCORE=0 --property=RuntimeMaxSec=145s --property=TasksMax=500 --property=NoNewPrivileges=yes --property=UMask=0077 --uid=nobody --gid=nogroup --working-directory="$root" --setenv=HOME="$root" -- "$@"
}
