package in.devansh.heimdall.management.config;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.RSAKey;

import java.math.BigInteger;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.interfaces.RSAPrivateCrtKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.RSAPublicKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;

/**
 * The RS256 keys: the private key that signs tokens, and the public keys (current and
 * previous) that verify them. Only public keys are ever published, at /.well-known/jwks.json.
 * Each key's id (kid) is its RFC 7638 thumbprint, so it is stable and needs no configuring.
 */
public final class JwtKeys {

    static final int MIN_KEY_BITS = 2048;

    private final RSAKey signingKey;
    private final JWKSet publicKeys;

    private JwtKeys(RSAKey signingKey, JWKSet publicKeys) {
        this.signingKey = signingKey;
        this.publicKeys = publicKeys;
    }

    public static JwtKeys load(String privateKey, String previousPublicKeys) {
        try {
            RSAPrivateCrtKey privateCrtKey = parsePrivateKey(privateKey);
            RSAPublicKey publicKey = (RSAPublicKey) KeyFactory.getInstance("RSA").generatePublic(
                    new RSAPublicKeySpec(privateCrtKey.getModulus(), privateCrtKey.getPublicExponent()));

            RSAKey signing = withThumbprint(new RSAKey.Builder(publicKey).privateKey(privateCrtKey));

            List<JWK> published = new ArrayList<JWK>();
            published.add(signing.toPublicJWK());
            if(previousPublicKeys != null) {
                for(String text : previousPublicKeys.split(",")) {
                    if(!text.trim().isEmpty()) {
                        RSAKey previous = withThumbprint(new RSAKey.Builder(parsePublicKey(text)));
                        if(!previous.getKeyID().equals(signing.getKeyID())) {
                            published.add(previous);
                        }
                    }
                }
            }
            return new JwtKeys(signing, new JWKSet(published));
        }
        catch(GeneralSecurityException | JOSEException | IllegalArgumentException | ClassCastException exception) {
            throw new IllegalStateException("security.jwt keys are invalid: " + exception.getMessage() +
                    ". Expected an RSA key of at least " + MIN_KEY_BITS + " bits, PKCS#8 for the private key " +
                    "and X.509 for previous public keys, as base64 or PEM (see scripts/generate-jwt-key.sh).", exception);
        }
    }

    public RSAKey getSigningKey() {
        return signingKey;
    }

    public String getKeyId() {
        return signingKey.getKeyID();
    }

    /** Every key a valid token may be signed with: the current one first. Public parts only. */
    public JWKSet getPublicKeys() {
        return publicKeys;
    }

    public Map<String, Object> toPublicJson() {
        return publicKeys.toJSONObject(true);
    }

    private static RSAKey withThumbprint(RSAKey.Builder builder) throws JOSEException {
        RSAKey key = builder.keyUse(KeyUse.SIGNATURE).algorithm(JWSAlgorithm.RS256).build();
        return new RSAKey.Builder(key).keyID(key.computeThumbprint().toString()).build();
    }

    static RSAPrivateCrtKey parsePrivateKey(String text) throws GeneralSecurityException {
        RSAPrivateCrtKey key = (RSAPrivateCrtKey) KeyFactory.getInstance("RSA")
                .generatePrivate(new PKCS8EncodedKeySpec(decode(text)));
        requireSize(key.getModulus());
        return key;
    }

    static RSAPublicKey parsePublicKey(String text) throws GeneralSecurityException {
        RSAPublicKey key = (RSAPublicKey) KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(decode(text)));
        requireSize(key.getModulus());
        return key;
    }

    private static void requireSize(BigInteger modulus) {
        if(modulus.bitLength() < MIN_KEY_BITS) {
            throw new IllegalArgumentException("the RSA key has " + modulus.bitLength() + " bits");
        }
    }

    /** Base64 DER, or PEM (also with its line breaks written as \n, as in a one-line .env value). */
    private static byte[] decode(String text) {
        String base64 = text.replace("\\n", "\n")
                .replaceAll("-----(BEGIN|END) [A-Z ]+-----", "")
                .replaceAll("\\s", "");
        return Base64.getDecoder().decode(base64);
    }
}
