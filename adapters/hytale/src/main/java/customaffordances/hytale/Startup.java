package customaffordances.hytale;

import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.event.events.player.PlayerSetupConnectEvent;
import java.util.function.Consumer;

/**
 * The start-up second. Hytale starts listening about a second before this
 * mod can register its overlay, and the overlay can't change while anyone is connected. So until it's
 * registered, a connecting player is refused with a line saying the server is still starting. The refusal stops after
 * {@link #CAP_MS} whatever has happened, and then an early joiner holds the overlay until the server empties, as
 * before. Operators can turn it off with {@code refuse_until_ready} in settings.json.
 */
final class Startup {
    static final long CAP_MS = 30_000;
    static final String REASON = "The server is still starting. Try again in a few seconds.";
    private static volatile long since = System.currentTimeMillis();
    private static volatile boolean ready, capLogged;
    private static volatile Consumer<String> log = s -> { };

    private Startup() {
    }

    /** At setup: the clock starts. */
    static void begin(Consumer<String> logTo) {
        log = logTo;
        since = System.currentTimeMillis();
        ready = false;
    }

    /** The overlay is registered (or there was nothing to register, or start-up failed): let players in. */
    static void ready() {
        if (!ready) log.accept("ready for players after " + (System.currentTimeMillis() - since) + " ms");
        ready = true;
    }

    static boolean isReady() {
        return ready;
    }

    /** True if a connection now should be refused. Package-private for the self-test. */
    static boolean refusing(long now) {
        if (ready) return false;
        Settings s = Engine.ports() == null ? null : Engine.ports().settings;
        if (s != null && !s.refuseUntilReady) return false;
        if (now - since >= CAP_MS) {
            if (!capLogged) {
                capLogged = true;
                log.accept("still not ready after " + CAP_MS / 1000 + " s: letting players in; the overlay will wait for an empty server");
            }
            return false;
        }
        return true;
    }

    static final String SETTLING = "The server is updating its blocks. Try again in a few seconds.";

    static void onConnect(PlayerSetupConnectEvent e) {
        if (e.isCancelled()) return;
        long now = System.currentTimeMillis();
        if (refusing(now)) {
            e.setCancelled(true);
            e.setReason(Message.raw(REASON));
            log.accept("refused " + e.getUsername() + " while starting up (" + (now - since) + " ms in)");
            return;
        }
        // While a pack change settles, a client still loading drops out on UpdateBlockTypes.
        Settings s = Engine.ports() == null ? null : Engine.ports().settings;
        if (now < Patch.settlingUntil && (s == null || s.refuseUntilReady)) {
            e.setCancelled(true);
            e.setReason(Message.raw(SETTLING));
            log.accept("refused " + e.getUsername() + " while a block-type change settles");
            return;
        }
        Patch.lastJoin = now; // joining: counts as connected until it's done (Patch.anyoneConnected)
    }
}
