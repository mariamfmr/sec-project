#!/bin/bash

# Variables
KEYSTORE="truststore.jks"
PASSWORD="changeit"

# Remove existing KeyStore
rm -f $KEYSTORE

# Create the KeyStore and add public keys for all nodes
keytool -genkeypair -alias node1 -keyalg EC -keysize 256 -validity 365 -keystore $KEYSTORE -storepass $PASSWORD -dname "CN=node1"
keytool -genkeypair -alias node2 -keyalg EC -keysize 256 -validity 365 -keystore $KEYSTORE -storepass $PASSWORD -dname "CN=node2"
keytool -genkeypair -alias node3 -keyalg EC -keysize 256 -validity 365 -keystore $KEYSTORE -storepass $PASSWORD -dname "CN=node3"
keytool -genkeypair -alias node4 -keyalg EC -keysize 256 -validity 365 -keystore $KEYSTORE -storepass $PASSWORD -dname "CN=node4"

echo "KeyStore created: $KEYSTORE"