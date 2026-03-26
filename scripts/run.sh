#!/bin/bash

set -euo pipefail

open_terminal() {
	local command="$1"
	local workdir
	workdir="$(pwd)"

	if [[ "$(uname)" == "Darwin" ]]; then
		osascript <<EOF
tell application "Terminal"
	activate
	do script "cd \"$workdir\"; $command"
end tell
EOF
	elif command -v gnome-terminal >/dev/null 2>&1; then
		gnome-terminal -- bash -lc "cd \"$workdir\"; $command; exec bash"
	elif command -v x-terminal-emulator >/dev/null 2>&1; then
		x-terminal-emulator -e bash -lc "cd \"$workdir\"; $command; exec bash"
	else
		echo "No supported terminal launcher found. Run commands manually:"
		echo "$command"
		return 1
	fi
}

launch_replica() {
	local id="$1"
	local port="$2"
	open_terminal "mvn exec:java -Dexec.mainClass='pt.tecnico.depchain.hotstuff.HotStuffReplicaLauncher' -Dexec.args='$id $port'"
}

launch_client() {
	local id="$1"
	open_terminal "mvn exec:java -Dexec.mainClass='pt.tecnico.depchain.client.ClientMain' -Dexec.args='$id'"
}

echo "[run.sh] Building project (protobuf + compile) before launching processes..."
mvn -q -DskipTests generate-sources compile
echo "[run.sh] Build complete. Launching replicas and clients..."

launch_replica "replica1" "9001"
launch_replica "replica2" "9002"
launch_replica "replica3" "9003"
launch_replica "replica4" "9004"
launch_client "client1"
launch_client "client2"