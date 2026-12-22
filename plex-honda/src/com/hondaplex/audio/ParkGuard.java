package com.hondaplex.audio;

/**
 * Decides from GPS speed whether video may show. It fails closed: no recent speed means no video.
 * It can't see the gear lever, so after any movement it wants a full minute of standing still,
 * which outlasts most traffic stops.
 */
class ParkGuard {
    static final float MOVING = 2f;              // metres per second, about 4.5 mph
    static final long STALE = 10000, FIRST_WAIT = 5000, WAIT_AFTER_MOVING = 60000;

    private long lastFix = -1, stillSince = -1;
    private boolean moved;

    void onSpeed(float speed, long now) {
        if (lastFix >= 0 && now - lastFix > STALE) stillSince = -1;   // unknown gap: start counting again
        lastFix = now;
        if (speed >= MOVING) { moved = true; stillSince = -1; }
        else if (stillSince < 0) stillSince = now;
    }

    boolean hasSpeed(long now) { return lastFix >= 0 && now - lastFix <= STALE; }

    /** Milliseconds of standing still required before video is allowed; 0 means allowed. */
    long waitMs(long now) {
        long need = moved ? WAIT_AFTER_MOVING : FIRST_WAIT;
        if (!hasSpeed(now) || stillSince < 0) return need;
        long left = Math.max(0, need - (now - stillSince));
        if (left == 0) moved = false;
        return left;
    }
}
