#!/bin/sh
# Dumps all databases once a day and keeps the newest 7 dumps.
set -u
while true; do
  file="/backups/tomato-$(date -u +%Y%m%dT%H%M%SZ).sql.gz"
  # pg_dumpall ends a complete dump with this line; without it the dump is not kept.
  if pg_dumpall --clean --if-exists > /tmp/dump.sql && tail -n 5 /tmp/dump.sql | grep -q "cluster dump complete"; then
    gzip -c /tmp/dump.sql > "$file.part" && mv "$file.part" "$file" && echo "Backup written: $file"
    ls -1t /backups/tomato-*.sql.gz | tail -n +8 | xargs -r rm -f
    delay=86400
  else
    echo "Backup FAILED, retrying in 10 minutes" >&2
    delay=600
  fi
  rm -f /tmp/dump.sql "$file.part"
  sleep "$delay"
done
