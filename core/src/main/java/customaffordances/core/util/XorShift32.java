package customaffordances.core.util;

/**
 * Reproducible randomness, the ecosystem's xorshift32:
 * shifts 13, 17, 5 on an unsigned 32-bit state. The seed comes from the adapter and is recorded, so a run can be
 * replayed. Test vectors: seed 1 gives 270369, 67634689, 2647435461; seed 2463534242 gives 723471715 first.
 */
public final class XorShift32 {
    private int x;

    /** A seed of 0 would stay 0 forever, so it's replaced by 1 (the same in every language). */
    public XorShift32(long seed) {
        int s = (int) (seed & 0xFFFFFFFFL);
        this.x = s == 0 ? 1 : s;
    }

    /** An independent stream i of a seed: seed XOR (0x9E3779B9 * (i + 1)) mod 2^32. */
    public static XorShift32 stream(long seed, int i) {
        long mixed = ((seed & 0xFFFFFFFFL) ^ ((0x9E3779B9L * (i + 1L)) & 0xFFFFFFFFL)) & 0xFFFFFFFFL;
        return new XorShift32(mixed);
    }

    /** The next value, unsigned, in 0 .. 2^32 - 1. */
    public long next() {
        x ^= x << 13;
        x ^= x >>> 17;
        x ^= x << 5;
        return x & 0xFFFFFFFFL;
    }

    /** A value in 0 .. bound - 1 (bound > 0), by the remainder of the next value. */
    public long below(long bound) {
        if (bound <= 0) throw new IllegalArgumentException("bound must be positive");
        return next() % bound;
    }

    /** The state, for recording a run. */
    public long state() {
        return x & 0xFFFFFFFFL;
    }
}
