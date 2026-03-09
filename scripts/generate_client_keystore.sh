#!/bin/bash

# Variables
KEY_DIR="src/main/java/pt/tecnico/depchain/keys"
KEYSTORE="$KEY_DIR/client_truststore.jks"
PASSWORD="changeit"

mkdir -p $KEY_DIR

# Remove existing KeyStore
rm -f $KEYSTORE

# Create the KeyStore and add public keys for all replicas
keytool -genkeypair -alias client1 -keyalg EC -keysize 256 -validity 365 -keystore $KEYSTORE -storepass $PASSWORD -dname "CN=client1"
keytool -genkeypair -alias client2 -keyalg EC -keysize 256 -validity 365 -keystore $KEYSTORE -storepass $PASSWORD -dname "CN=client2"

echo "KeyStore created: $KEYSTORE"