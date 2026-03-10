package pt.tecnico.depchain.crypto;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import threshsig.GroupKey;
import threshsig.KeyShare;
import threshsig.SigShare;

/**
 * Unit tests for {@link ThresholdCrypto}, focusing on the Byzantine-tolerant
 * {@link ThresholdCrypto#combineFirstValid} method added to handle invalid partial
 * signatures supplied by faulty replicas.
 *
 * Setup: 3-of-4 threshold scheme (k=3, n=4, f=1), matching the production parameters.
 */
class ThresholdCryptoTest {
    private static GroupKey groupKey;
    private static KeyShare[] keyShares;  // indices 0-3
    private static final byte[] MESSAGE = "test-vote|0|42".getBytes();

    @BeforeAll
    static void generateKeys() throws Exception {
        Object[] keys = ThresholdCrypto.generateKeys(3, 4);
        groupKey = (GroupKey)keys[0];
        keyShares = new KeyShare[4];
        for (int i = 0; i < 4; i++) {
            keyShares[i] = (KeyShare)keys[i + 1];
        }
    }

    // -----------------------------------------------------------------------
    // combine (baseline)
    // -----------------------------------------------------------------------

    @Test
    void combine_allValidShares_returnsPackedBytes() throws Exception {
        SigShare[] shares = signSome(MESSAGE, 3);  // exactly k=3
        byte[] packed = ThresholdCrypto.combine(MESSAGE, shares, groupKey);
        assertNotNull(packed);
        assertTrue(packed.length > 0);
    }

    @Test
    void combine_resultVerifies() throws Exception {
        SigShare[] shares = signSome(MESSAGE, 3);  // exactly k=3
        byte[] packed = ThresholdCrypto.combine(MESSAGE, shares, groupKey);
        assertTrue(ThresholdCrypto.verify(MESSAGE, packed, groupKey),
                   "Combined signature should verify against the group key");
    }

    @Test
    void combine_wrongMessage_doesNotVerify() throws Exception {
        SigShare[] shares = signSome(MESSAGE, 3);  // exactly k=3
        byte[] packed = ThresholdCrypto.combine(MESSAGE, shares, groupKey);
        byte[] wrongMsg = "different-message".getBytes();
        assertFalse(ThresholdCrypto.verify(wrongMsg, packed, groupKey),
                    "Signature produced for MESSAGE must not verify against a different message");
    }

    // -----------------------------------------------------------------------
    // combineFirstValid — happy path
    // -----------------------------------------------------------------------

    @Test
    void combineFirstValid_exactlyKShares_succeedsLikeCombine() throws Exception {
        SigShare[] shares = signAll(MESSAGE);
        SigShare[] kShares = java.util.Arrays.copyOf(shares, 3);  // exactly k=3
        byte[] packed = ThresholdCrypto.combineFirstValid(MESSAGE, kShares, groupKey);
        assertTrue(ThresholdCrypto.verify(MESSAGE, packed, groupKey));
    }

    @Test
    void combineFirstValid_allFourShares_succeeds() throws Exception {
        SigShare[] shares = signAll(MESSAGE);
        byte[] packed = ThresholdCrypto.combineFirstValid(MESSAGE, shares, groupKey);
        assertTrue(ThresholdCrypto.verify(MESSAGE, packed, groupKey));
    }

    // -----------------------------------------------------------------------
    // combineFirstValid — one bad share (Byzantine replica)
    // -----------------------------------------------------------------------

    @Test
    void combineFirstValid_oneBadShareAmongFour_stillSucceeds() throws Exception {
        SigShare[] shares = signAll(MESSAGE);

        // Replace share[0] with a share signed over a different message → invalid sig
        SigShare badShare = keyShares[0].sign("tampered-message".getBytes());
        SigShare[] candidates = new SigShare[] {badShare, shares[1], shares[2], shares[3]};

        byte[] packed = ThresholdCrypto.combineFirstValid(MESSAGE, candidates, groupKey);
        assertTrue(ThresholdCrypto.verify(MESSAGE, packed, groupKey),
                   "combineFirstValid must succeed when exactly one of four shares is invalid (f=1)");
    }

    @Test
    void combineFirstValid_lastShareBad_stillSucceeds() throws Exception {
        SigShare[] shares = signAll(MESSAGE);

        SigShare badShare = keyShares[3].sign("tampered".getBytes());
        SigShare[] candidates = new SigShare[] {shares[0], shares[1], shares[2], badShare};

        byte[] packed = ThresholdCrypto.combineFirstValid(MESSAGE, candidates, groupKey);
        assertTrue(ThresholdCrypto.verify(MESSAGE, packed, groupKey));
    }

    // -----------------------------------------------------------------------
    // combineFirstValid — failure cases
    // -----------------------------------------------------------------------

    @Test
    void combineFirstValid_fewerThanKCandidates_throws() {
        SigShare[] shares = signSome(MESSAGE, 2);  // only k-1 = 2 shares
        assertThrows(Exception.class,
                     ()
                         -> ThresholdCrypto.combineFirstValid(MESSAGE, shares, groupKey),
                     "Must throw when fewer than k candidates are provided");
    }

    @Test
    void combineFirstValid_twoBadSharesAmongFour_throws() throws Exception {
        SigShare[] shares = signAll(MESSAGE);

        // Two replicas are Byzantine → no valid k-subset exists with k=3, n=4
        SigShare bad0 = keyShares[0].sign("bad0".getBytes());
        SigShare bad1 = keyShares[1].sign("bad1".getBytes());
        SigShare[] candidates = new SigShare[] {bad0, bad1, shares[2], shares[3]};

        assertThrows(Exception.class,
                     ()
                         -> ThresholdCrypto.combineFirstValid(MESSAGE, candidates, groupKey),
                     "Must throw when two of four shares are invalid (exceeds f=1)");
    }

    // -----------------------------------------------------------------------
    // sigShareToBytes / sigShareFromBytes round-trip
    // -----------------------------------------------------------------------

    @Test
    void sigShareSerialisation_roundTrip_verifies() throws Exception {
        SigShare original = keyShares[0].sign(MESSAGE);
        byte[] bytes = ThresholdCrypto.sigShareToBytes(original);
        SigShare restored = ThresholdCrypto.sigShareFromBytes(bytes);

        // Combine restored share with two others and verify the QC
        SigShare[] combo = new SigShare[] {restored, keyShares[1].sign(MESSAGE), keyShares[2].sign(MESSAGE)};
        byte[] packed = ThresholdCrypto.combine(MESSAGE, combo, groupKey);
        assertTrue(ThresholdCrypto.verify(MESSAGE, packed, groupKey),
                   "A round-tripped SigShare must still produce a valid combined signature");
    }

    @Test
    void sigShareFromBytes_garbage_throws() {
        byte[] garbage = new byte[] {0x00, 0x01, 0x02};
        assertThrows(Exception.class,
                     ()
                         -> ThresholdCrypto.sigShareFromBytes(garbage),
                     "Deserializing random bytes must throw, not return a silently invalid share");
    }

    // -----------------------------------------------------------------------
    // Helpers
    // -----------------------------------------------------------------------

    private SigShare[] signAll(byte[] msg) {
        SigShare[] shares = new SigShare[4];
        for (int i = 0; i < 4; i++) shares[i] = keyShares[i].sign(msg);
        return shares;
    }

    private SigShare[] signSome(byte[] msg, int count) {
        SigShare[] shares = new SigShare[count];
        for (int i = 0; i < count; i++) shares[i] = keyShares[i].sign(msg);
        return shares;
    }
}
