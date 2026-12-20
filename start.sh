#!/bin/sh
set -e
cd /app
java -Xmx256m -jar backend.jar &
BACKEND_PID=$!
# wait for backend health (max ~90s)
i=0; while [ $i -lt 90 ]; do curl -sf http://localhost:8080/api/health >/dev/null && break; i=$((i+1)); sleep 1; done
cd /app/frontend
PORT=${PORT:-3000} HOSTNAME=0.0.0.0 node server.js &
FRONT_PID=$!
trap "kill $BACKEND_PID $FRONT_PID" TERM INT
wait $FRONT_PID
