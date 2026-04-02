package pt.tecnico.depchain.crypto;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import threshsig.GroupKey;
import threshsig.KeyShare;
import threshsig.SigShare;

class ThresholdCryptoTest {
    private static GroupKey groupKey;
    private static KeyShare[] keyShares;
    private static final byte[] MESSAGE = "test-vote|0|42".getBytes();
    private static final byte[] GARBAGE_MESSAGE = "garbage-data".getBytes();

    // Generates a 3-of-4 threshold key set used by all tests in this class.
    @BeforeAll
    static void generateKeys() throws Exception {
        Object[] keys = ThresholdCrypto.generateKeys(3, 4);
        groupKey = (GroupKey)keys[0];
        keyShares = new KeyShare[4];
        for (int i = 0; i < 4; i++) {
            keyShares[i] = (KeyShare)keys[i + 1];
        }
    }

    // Verifies baseline combine returns non-empty packed bytes with valid shares.
    @Test
    void combine_allValidShares_returnsPackedBytes() throws Exception {
        SigShare[] shares = signSome(MESSAGE, 3);
        byte[] packed = ThresholdCrypto.combine(MESSAGE, shares, groupKey);
        assertNotNull(packed);
        assertTrue(packed.length > 0);
    }

    // Verifies a combined signature generated from valid shares passes group verification.
    @Test
    void combine_resultVerifies() throws Exception {
        SigShare[] shares = signSome(MESSAGE, 3);
        byte[] packed = ThresholdCrypto.combine(MESSAGE, shares, groupKey);
        assertTrue(ThresholdCrypto.verify(MESSAGE, packed, groupKey),
                   "Combined signature should verify against the group key");
    }

    // Verifies a signature for one message does not verify against a different message.
    @Test
    void combine_wrongMessage_doesNotVerify() throws Exception {
        SigShare[] shares = signSome(MESSAGE, 3);
        byte[] packed = ThresholdCrypto.combine(MESSAGE, shares, groupKey);
        byte[] wrongMsg = "different-message".getBytes();
        assertFalse(ThresholdCrypto.verify(wrongMsg, packed, groupKey),
                    "Signature produced for MESSAGE must not verify against a different message");
    }

    // Verifies combineFirstValid succeeds when given exactly k valid shares.
    @Test
    void combineFirstValid_exactlyKShares_succeedsLikeCombine() throws Exception {
        SigShare[] shares = signAll(MESSAGE);
        SigShare[] kShares = java.util.Arrays.copyOf(shares, 3);
        byte[] packed = ThresholdCrypto.combineFirstValid(MESSAGE, kShares, groupKey);
        assertTrue(ThresholdCrypto.verify(MESSAGE, packed, groupKey));
    }

    // Verifies combineFirstValid succeeds when all n shares are provided.
    @Test
    void combineFirstValid_allFourShares_succeeds() throws Exception {
        SigShare[] shares = signAll(MESSAGE);
        byte[] packed = ThresholdCrypto.combineFirstValid(MESSAGE, shares, groupKey);
        assertTrue(ThresholdCrypto.verify(MESSAGE, packed, groupKey));
    }

    // Verifies combineFirstValid tolerates one invalid share among four candidates.
    @Test
    void combineFirstValid_oneBadShareAmongFour_stillSucceeds() throws Exception {
        SigShare[] shares = signAll(MESSAGE);

        SigShare badShare = keyShares[0].sign("tampered-message".getBytes());
        SigShare[] candidates = new SigShare[] {badShare, shares[1], shares[2], shares[3]};

        byte[] packed = ThresholdCrypto.combineFirstValid(MESSAGE, candidates, groupKey);
        assertTrue(ThresholdCrypto.verify(MESSAGE, packed, groupKey),
                   "combineFirstValid must succeed when exactly one of four shares is invalid (f=1)");
    }

    // Verifies combineFirstValid still succeeds when the invalid share is in a different position.
    @Test
    void combineFirstValid_lastShareBad_stillSucceeds() throws Exception {
        SigShare[] shares = signAll(MESSAGE);

        SigShare badShare = keyShares[3].sign("tampered".getBytes());
        SigShare[] candidates = new SigShare[] {shares[0], shares[1], shares[2], badShare};

        byte[] packed = ThresholdCrypto.combineFirstValid(MESSAGE, candidates, groupKey);
        assertTrue(ThresholdCrypto.verify(MESSAGE, packed, groupKey));
    }

    // Verifies combineFirstValid throws when fewer than k candidate shares are provided.
    @Test
    void combineFirstValid_fewerThanKCandidates_throws() {
        SigShare[] shares = signSome(MESSAGE, 2);
        assertThrows(Exception.class,
                     ()
                         -> ThresholdCrypto.combineFirstValid(MESSAGE, shares, groupKey),
                     "Must throw when fewer than k candidates are provided");
    }

    // Verifies combineFirstValid throws when more than f faulty shares make recovery impossible.
    @Test
    void combineFirstValid_twoBadSharesAmongFour_throws() throws Exception {
        SigShare[] shares = signAll(MESSAGE);

        SigShare bad0 = keyShares[0].sign("bad0".getBytes());
        SigShare bad1 = keyShares[1].sign("bad1".getBytes());
        SigShare[] candidates = new SigShare[] {bad0, bad1, shares[2], shares[3]};

        assertThrows(Exception.class,
                     ()
                         -> ThresholdCrypto.combineFirstValid(MESSAGE, candidates, groupKey),
                     "Must throw when two of four shares are invalid (exceeds f=1)");
    }

    // Leader signs with garbage data instead of the intended message, causing verification to fail.
    @Test
    void leaderSignsWithGarbageData_failsVerification() throws Exception {
        SigShare garbageSigShare = keyShares[0].sign(GARBAGE_MESSAGE);

        SigShare[] validShares = new SigShare[] {garbageSigShare,  // Garbage signature from the leader
                                                 keyShares[1].sign(MESSAGE), keyShares[2].sign(MESSAGE)};

        Exception exception = assertThrows(Exception.class,
                                           ()
                                               -> ThresholdCrypto.combine(MESSAGE, validShares, groupKey),
                                           "ThresholdCrypto.combine should fail when one of the shares is invalid");

        assertTrue(exception.getMessage().contains("SigShare verification failed"),
                   "Expected SigShare verification failure due to garbage data");
    }

    // Verifies serializing and deserializing a share preserves its usability in combination.
    @Test
    void sigShareSerialisation_roundTrip_verifies() throws Exception {
        SigShare original = keyShares[0].sign(MESSAGE);
        byte[] bytes = ThresholdCrypto.sigShareToBytes(original);
        SigShare restored = ThresholdCrypto.sigShareFromBytes(bytes);

        SigShare[] combo = new SigShare[] {restored, keyShares[1].sign(MESSAGE), keyShares[2].sign(MESSAGE)};
        byte[] packed = ThresholdCrypto.combine(MESSAGE, combo, groupKey);
        assertTrue(ThresholdCrypto.verify(MESSAGE, packed, groupKey),
                   "A round-tripped SigShare must still produce a valid combined signature");
    }

    // Verifies deserializing malformed bytes fails instead of producing a valid share.
    @Test
    void sigShareFromBytes_garbage_throws() {
        byte[] garbage = new byte[] {0x00, 0x01, 0x02};
        assertThrows(Exception.class,
                     ()
                         -> ThresholdCrypto.sigShareFromBytes(garbage),
                     "Deserializing random bytes must throw, not return a silently invalid share");
    }

    // Signs the provided message with every key share and returns all generated shares.
    private SigShare[] signAll(byte[] msg) {
        SigShare[] shares = new SigShare[4];
        for (int i = 0; i < 4; i++) shares[i] = keyShares[i].sign(msg);
        return shares;
    }

    // Signs the provided message with the first count shares and returns that subset.
    private SigShare[] signSome(byte[] msg, int count) {
        SigShare[] shares = new SigShare[count];
        for (int i = 0; i < count; i++) shares[i] = keyShares[i].sign(msg);
        return shares;
    }
}
