#!/usr/bin/env bash
# Generates a self-signed TLS keypair for the FTP server and a truststore for the client.
# Usage: ./scripts/gen-tls-certs.sh [output-dir]
# Output: server.keystore  — load with -Djavax.net.ssl.keyStore / keyStorePassword
#         client.truststore — load with -Djavax.net.ssl.trustStore / trustStorePassword
set -euo pipefail

OUTDIR="${1:-certs}"
mkdir -p "$OUTDIR"

KEYSTORE="$OUTDIR/server.keystore"
TRUSTSTORE="$OUTDIR/client.truststore"
CERT="$OUTDIR/server.cer"
ALIAS="myftpserver"
STOREPASS="changeit"
KEYPASS="changeit"
VALIDITY=3650  # 10 years

echo "==> Generating server keypair in $KEYSTORE"
keytool -genkeypair \
  -alias "$ALIAS" \
  -keyalg RSA \
  -keysize 2048 \
  -validity "$VALIDITY" \
  -keystore "$KEYSTORE" \
  -storepass "$STOREPASS" \
  -keypass "$KEYPASS" \
  -dname "CN=localhost, OU=FTP, O=MyFTP, L=Local, ST=Local, C=US" \
  -ext "SAN=dns:localhost,ip:127.0.0.1"

echo "==> Exporting certificate to $CERT"
keytool -exportcert \
  -alias "$ALIAS" \
  -keystore "$KEYSTORE" \
  -storepass "$STOREPASS" \
  -file "$CERT" \
  -rfc

echo "==> Importing certificate into client truststore $TRUSTSTORE"
keytool -importcert \
  -alias "$ALIAS" \
  -file "$CERT" \
  -keystore "$TRUSTSTORE" \
  -storepass "$STOREPASS" \
  -noprompt

echo ""
echo "Done. Start the server with:"
echo "  java -Djavax.net.ssl.keyStore=$KEYSTORE \\"
echo "       -Djavax.net.ssl.keyStorePassword=$STOREPASS \\"
echo "       -cp FTP-Server/bin myftpserver 2121 2122 --tls"
echo ""
echo "Start the client with:"
echo "  java -Djavax.net.ssl.trustStore=$TRUSTSTORE \\"
echo "       -Djavax.net.ssl.trustStorePassword=$STOREPASS \\"
echo "       -cp FTP-Client/bin myftp localhost 2121 2122 --tls"
