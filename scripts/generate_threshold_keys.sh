#!/bin/bash
# Generates RSA threshold key shares for all replicas.
# Usage: ./scripts/generate_threshold_keys.sh
#
# Produces:
#   src/main/java/pt/tecnico/depchain/keys/threshold_group.key  (shared public key)
#   src/main/java/pt/tecnico/depchain/keys/threshold_share_replica1.key
#   src/main/java/pt/tecnico/depchain/keys/threshold_share_replica2.key
#   ...
#
# The generation is done by a small Java program that calls ThresholdCrypto.generateKeys().

set -e

KEY_DIR="src/main/java/pt/tecnico/depchain/keys"
mkdir -p "$KEY_DIR"

mvn compile

mvn exec:java \
  -Dexec.mainClass="pt.tecnico.depchain.crypto.ThresholdKeyGen" \
  -Dexec.args="$KEY_DIR"

echo "Threshold keys written to $KEY_DIR"
