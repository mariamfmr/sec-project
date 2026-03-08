#!/bin/bash

# Variables
KEY_DIR="src/main/java/pt/tecnico/depchain/keys"
KEYSTORE="$KEY_DIR/truststore.jks"
PASSWORD="changeit"

mkdir -p $KEY_DIR

# Remove existing KeyStore
rm -f $KEYSTORE

# Create the KeyStore and add public keys for all replicas
keytool -genkeypair -alias replica1 -keyalg EC -keysize 256 -validity 365 -keystore $KEYSTORE -storepass $PASSWORD -dname "CN=replica1"
keytool -genkeypair -alias replica2 -keyalg EC -keysize 256 -validity 365 -keystore $KEYSTORE -storepass $PASSWORD -dname "CN=replica2"
keytool -genkeypair -alias replica3 -keyalg EC -keysize 256 -validity 365 -keystore $KEYSTORE -storepass $PASSWORD -dname "CN=replica3"
keytool -genkeypair -alias replica4 -keyalg EC -keysize 256 -validity 365 -keystore $KEYSTORE -storepass $PASSWORD -dname "CN=replica4"

echo "KeyStore created: $KEYSTORE"