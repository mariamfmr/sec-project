package pt.tecnico.depchain.crypto;

import threshsig.Dealer;
import threshsig.GroupKey;
import threshsig.KeyShare;
import threshsig.SigShare;

import java.io.*;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.math.BigInteger;

/**
 * Utility class for Shoup threshold RSA signatures.
 *
 * GroupKey and KeyShare are not Serializable, so we serialise their fields
 * manually with DataOutputStream, using reflection for:
 *   - KeyShare.groupVerifier (private, no getter)
 *   - threshsig.Verifier construction (package-private class)
 *
 * SigShare wire format preserves the full Verifier so SigShare.verify()
 * can run its proof-of-knowledge check (CHECKVERIFIER) on each share.
 */
public final class ThresholdCrypto {

    private static final int RSA_BIT_LENGTH = 1024;

    private ThresholdCrypto() {}

    // -------------------------------------------------------------------------
    // Key generation
    // -------------------------------------------------------------------------

    /**
     * Generate a (k-of-n) RSA threshold keypair.
     *
     * @param k minimum number of shares needed to produce a valid signature
     * @param n total number of shares (one per replica)
     * @return [0] = GroupKey, [1..n] = KeyShare for each replica
     */
    public static Object[] generateKeys(int k, int n) throws Exception {
        Dealer dealer = new Dealer(RSA_BIT_LENGTH);
        dealer.generateKeys(k, n);
        Object[] result = new Object[n + 1];
        result[0] = dealer.getGroupKey();
        KeyShare[] shares = dealer.getShares();
        for (int i = 0; i < n; i++) {
            result[i + 1] = shares[i];
        }
        return result;
    }

    // -------------------------------------------------------------------------
    // GroupKey disk serialisation
    // Format: k (int), l (int), e (BigInt), n (BigInt)
    // GroupKey(k, l, keysize, v, e, n) — keysize and v are unused by the class
    // -------------------------------------------------------------------------

    public static void saveGroupKey(GroupKey gk, String path) throws IOException {
        try (DataOutputStream dos = new DataOutputStream(new FileOutputStream(path))) {
            dos.writeInt(gk.getK());
            dos.writeInt(gk.getL());
            writeBigInt(dos, gk.getExponent());
            writeBigInt(dos, gk.getModulus());
        }
    }

    public static GroupKey loadGroupKey(String path) throws IOException {
        try (DataInputStream dis = new DataInputStream(new FileInputStream(path))) {
            int k = dis.readInt();
            int l = dis.readInt();
            BigInteger e = readBigInt(dis);
            BigInteger n = readBigInt(dis);
            return new GroupKey(k, l, 0, BigInteger.ZERO, e, n);
        }
    }

    // -------------------------------------------------------------------------
    // KeyShare disk serialisation
    // Format: id (int), secret (BigInt), verifier (BigInt), groupVerifier (BigInt)
    // n and delta (= l!) are recomputed from the GroupKey at load time.
    // groupVerifier has no public getter — accessed via reflection.
    // -------------------------------------------------------------------------

    public static void saveKeyShare(KeyShare ks, String path) throws IOException {
        try {
            Field gvField = KeyShare.class.getDeclaredField("groupVerifier");
            gvField.setAccessible(true);
            BigInteger groupVerifier = (BigInteger) gvField.get(ks);
            try (DataOutputStream dos = new DataOutputStream(new FileOutputStream(path))) {
                dos.writeInt(ks.getId());
                writeBigInt(dos, ks.getSecret());
                writeBigInt(dos, ks.getVerifier());
                writeBigInt(dos, groupVerifier);
            }
        } catch (NoSuchFieldException | IllegalAccessException e) {
            throw new IOException("Cannot read KeyShare.groupVerifier via reflection", e);
        }
    }

    /** Requires the GroupKey to recompute n and delta (= l!). */
    public static KeyShare loadKeyShare(String path, GroupKey gk) throws IOException {
        try (DataInputStream dis = new DataInputStream(new FileInputStream(path))) {
            int id = dis.readInt();
            BigInteger secret = readBigInt(dis);
            BigInteger verifier = readBigInt(dis);
            BigInteger groupVerifier = readBigInt(dis);
            BigInteger n = gk.getModulus();
            BigInteger delta = factorial(gk.getL());
            KeyShare ks = new KeyShare(id, secret, n, delta);
            ks.setVerifiers(verifier, groupVerifier);
            return ks;
        }
    }

    // -------------------------------------------------------------------------
    // Signing and combination
    // -------------------------------------------------------------------------

    /**
     * Produce a partial signature (SigShare) for the given message bytes.
     */
    public static SigShare sign(byte[] message, KeyShare share) {
        return share.sign(message);
    }

    /**
     * Validate k SigShares and pack them into a byte[] for QC storage.
     * Uses SigShare.verify() (the actual combine+verify in the library).
     * Throws if the shares are invalid or insufficient.
     */
    public static byte[] combine(byte[] message, SigShare[] shares, GroupKey groupKey) throws Exception {
        boolean ok = SigShare.verify(message, shares,
                groupKey.getK(), groupKey.getL(),
                groupKey.getModulus(), groupKey.getExponent());
        if (!ok) throw new Exception("SigShare verification failed: one or more shares are invalid");
        return packShares(shares);
    }

    /**
     * Like {@link #combine} but tolerates up to one invalid share by trying all
     * k-sized subsets of {@code candidates} and returning the first that verifies.
     *
     * With n=4, f=1, k=3 there are at most C(4,3)=4 subsets to try, so this is
     * cheap. If no valid k-subset exists the method throws.
     */
    public static byte[] combineFirstValid(byte[] message, SigShare[] candidates, GroupKey groupKey) throws Exception {
        int k = groupKey.getK();
        if (candidates.length < k) {
            throw new Exception("Not enough shares: need " + k + ", have " + candidates.length);
        }
        // Fast path: only one possible combination
        if (candidates.length == k) {
            return combine(message, candidates, groupKey);
        }
        // Try each candidate subset by excluding one share at a time.
        // One exclusion will succeed when exactly one share is Byzantine-faulty.
        Exception lastFailure = null;
        for (int exclude = 0; exclude < candidates.length; exclude++) {
            SigShare[] subset = new SigShare[candidates.length - 1];
            int j = 0;
            for (int i = 0; i < candidates.length; i++) {
                if (i != exclude) subset[j++] = candidates[i];
            }
            if (subset.length < k) continue;
            try {
                return combine(message, subset, groupKey);
            } catch (Exception e) {
                lastFailure = e;
            }
        }
        throw new Exception("No valid k-subset found among " + candidates.length + " candidates", lastFailure);
    }

    /**
     * Verify a packed set of SigShares (as stored in a QC) against the group public key.
     */
    public static boolean verify(byte[] message, byte[] packedShares, GroupKey groupKey) {
        try {
            SigShare[] shares = unpackShares(packedShares);
            return SigShare.verify(message, shares,
                    groupKey.getK(), groupKey.getL(),
                    groupKey.getModulus(), groupKey.getExponent());
        } catch (Exception e) {
            return false;
        }
    }

    // -------------------------------------------------------------------------
    // SigShare wire serialisation
    // Format: id (int), sig (BigInt), z (BigInt), c (BigInt),
    //         shareVerifier (BigInt), groupVerifier (BigInt)
    // Verifier is package-private so we access its fields via reflection.
    // -------------------------------------------------------------------------

    public static byte[] sigShareToBytes(SigShare share) throws IOException {
        try {
            Field verField = SigShare.class.getDeclaredField("sigVerifier");
            verField.setAccessible(true);
            Object ver = verField.get(share);
            Class<?> verClass = ver.getClass();
            Method mZ  = verClass.getMethod("getZ");          
            mZ.setAccessible(true);
            Method mC  = verClass.getMethod("getC");         
            mC.setAccessible(true);
            Method mSV = verClass.getMethod("getShareVerifier");
            mSV.setAccessible(true);
            Method mGV = verClass.getMethod("getGroupVerifier");
            mGV.setAccessible(true);
            BigInteger z  = (BigInteger) mZ.invoke(ver);
            BigInteger c  = (BigInteger) mC.invoke(ver);
            BigInteger sv = (BigInteger) mSV.invoke(ver);
            BigInteger gv = (BigInteger) mGV.invoke(ver);
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            DataOutputStream dos = new DataOutputStream(baos);
            dos.writeInt(share.getId());
            writeBigInt(dos, share.getSig());
            writeBigInt(dos, z);
            writeBigInt(dos, c);
            writeBigInt(dos, sv);
            writeBigInt(dos, gv);
            return baos.toByteArray();
        } catch (ReflectiveOperationException e) {
            throw new IOException("Cannot access SigShare.sigVerifier via reflection", e);
        }
    }

    public static SigShare sigShareFromBytes(byte[] bytes) throws IOException {
        DataInputStream dis = new DataInputStream(new ByteArrayInputStream(bytes));
        int id         = dis.readInt();
        BigInteger sig = readBigInt(dis);
        BigInteger z   = readBigInt(dis);
        BigInteger c   = readBigInt(dis);
        BigInteger sv  = readBigInt(dis);
        BigInteger gv  = readBigInt(dis);
        try {
            // threshsig.Verifier is package-private; construct via reflection
            Class<?> verClass = Class.forName("threshsig.Verifier");
            Constructor<?> verCtor = verClass.getDeclaredConstructors()[0];
            verCtor.setAccessible(true);
            Object ver = verCtor.newInstance(z, c, sv, gv);
            // SigShare 3-param ctor: SigShare(int, BigInteger, Verifier)
            Constructor<?> ssCtor = null;
            for (Constructor<?> ctor : SigShare.class.getDeclaredConstructors()) {
                if (ctor.getParameterCount() == 3) { ssCtor = ctor; break; }
            }
            return (SigShare) ssCtor.newInstance(id, sig, ver);
        } catch (ReflectiveOperationException e) {
            throw new IOException("Cannot reconstruct SigShare via reflection", e);
        }
    }

    // -------------------------------------------------------------------------
    // Pack / unpack SigShare[] to/from a single byte[] (QC storage)
    // Each entry: length (int) + sigShareToBytes output
    // -------------------------------------------------------------------------

    private static byte[] packShares(SigShare[] shares) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        DataOutputStream dos = new DataOutputStream(baos);
        dos.writeInt(shares.length);
        for (SigShare s : shares) {
            byte[] item = sigShareToBytes(s);
            dos.writeInt(item.length);
            dos.write(item);
        }
        return baos.toByteArray();
    }

    private static SigShare[] unpackShares(byte[] data) throws IOException {
        DataInputStream dis = new DataInputStream(new ByteArrayInputStream(data));
        int count = dis.readInt();
        SigShare[] shares = new SigShare[count];
        for (int i = 0; i < count; i++) {
            int len = dis.readInt();
            byte[] item = new byte[len];
            dis.readFully(item);
            shares[i] = sigShareFromBytes(item);
        }
        return shares;
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private static void writeBigInt(DataOutputStream dos, BigInteger bi) throws IOException {
        byte[] b = bi.toByteArray();
        dos.writeInt(b.length);
        dos.write(b);
    }

    private static BigInteger readBigInt(DataInputStream dis) throws IOException {
        int len = dis.readInt();
        byte[] b = new byte[len];
        dis.readFully(b);
        return new BigInteger(b);
    }

    private static BigInteger factorial(int l) {
        BigInteger x = BigInteger.ONE;
        for (int i = 1; i <= l; i++) x = x.multiply(BigInteger.valueOf(i));
        return x;
    }
}
