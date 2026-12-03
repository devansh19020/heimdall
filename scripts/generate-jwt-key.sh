#!/usr/bin/env sh
# Prints a new RS256 signing key for API Management as a .env line:
#   ./scripts/generate-jwt-key.sh >> .env
# The key is a 3072-bit RSA private key, PKCS#8 DER, base64 on one line. Keep it secret: anyone
# holding it can sign tokens. Only management needs it; analytics reads the public key from
# management's /.well-known/jwks.json.
#
# To rotate: before replacing GATEKEEPER_JWT_PRIVATE_KEY, put the current key's public half in
# GATEKEEPER_JWT_PREVIOUS_PUBLIC_KEYS (print it with: ./scripts/generate-jwt-key.sh --public-of "<old key>"),
# so tokens signed with it stay valid until they expire (15 minutes). Then remove it.
set -eu

if [ "${1:-}" = "--public-of" ]; then
  printf '%s' "${2:?usage: --public-of <base64 private key>}" | base64 -d \
    | openssl pkey -inform DER -pubout -outform DER | base64 | tr -d '\n'
  echo
  exit 0
fi

key=$(openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:3072 2>/dev/null \
  | openssl pkcs8 -topk8 -nocrypt -outform DER | base64 | tr -d '\n')
echo "GATEKEEPER_JWT_PRIVATE_KEY=$key"
