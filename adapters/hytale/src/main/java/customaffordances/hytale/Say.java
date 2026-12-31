package customaffordances.hytale;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Telling one player something. The core hands back either a translation key ({@code customaffordances.message.*},
 * in this jar's language file) or a rule's own text; a key has no spaces and a dot, text has a space.
 */
final class Say {
    private static final Map<String, Long> LAST = new ConcurrentHashMap<>();

    private Say() {
    }

    /** Separates a key from its {@code {items}} parameter, and the stacks in it ({@link #withItems}). */
    static final char PARAM = '\u001F', NEXT = '\u001E';
    /** Between an item id and the stack's own name (its display metadata), in a packed item. */
    static final char NAMED = '\u001D';

    /** A translation key (no spaces, a dot) or plain text. */
    static Message text(String keyOrText) {
        boolean key = keyOrText.indexOf(' ') < 0 && keyOrText.indexOf('.') > 0;
        return key ? Message.translation(keyOrText) : Message.raw(keyOrText);
    }

    static Message message(String keyOrText) {
        int p = keyOrText.indexOf(PARAM);
        if (p > 0) return Message.translation(keyOrText.substring(0, p)).param("items", items(keyOrText.substring(p + 1)));
        boolean key = keyOrText.indexOf(' ') < 0 && keyOrText.indexOf('.') > 0;
        return key ? Message.translation(keyOrText) : Message.raw(keyOrText);
    }

    /**
     * A key whose {@code {items}} is filled with the stacks' names in the player's language ("2 Stick, 1 Salt"), as
     * one string, so it travels through the core like any message.
     */
    static String withItems(String key, java.util.List<LootLists.Stack> stacks) {
        StringBuilder b = new StringBuilder(key).append(PARAM);
        for (int k = 0; k < stacks.size(); k++) {
            if (k > 0) b.append(NEXT);
            b.append(stacks.get(k).count()).append(' ').append(stacks.get(k).item());
        }
        return b.toString();
    }

    private static Message items(String packed) {
        java.util.List<Message> parts = new java.util.ArrayList<>();
        int start = 0;
        while (start <= packed.length()) {
            int end = packed.indexOf(NEXT, start);
            if (end < 0) end = packed.length();
            String one = packed.substring(start, end);
            int sp = one.indexOf(' ');
            if (sp > 0) {
                if (!parts.isEmpty()) parts.add(Message.raw(", "));
                String what = one.substring(sp + 1);
                int nm = what.indexOf(NAMED);
                String name = nm < 0 ? null : what.substring(nm + 1);
                if (nm >= 0) what = what.substring(0, nm);
                String id = LootOutcome.gameId(what);
                com.hypixel.hytale.server.core.asset.type.item.config.Item item = id == null ? null
                    : com.hypixel.hytale.server.core.asset.type.item.config.Item.getAssetMap().getAsset(id);
                parts.add(Message.raw(one.substring(0, sp) + " "));
                parts.add(name != null ? text(name) : item != null ? item.getTranslationMessage() : Message.raw(what));
            }
            start = end + 1;
        }
        return Message.join(parts.toArray(new Message[0]));
    }

    /** "On the shelf: 3 Old Scroll, 1 Book, and 14 more.". */
    static void onShelf(PlayerRef p, java.util.List<LootLists.Stack> shown, int more) {
        if (p == null || shown.isEmpty()) return;
        String packed = withItems("x", shown);
        Message items = items(packed.substring(packed.indexOf(PARAM) + 1));
        p.sendMessage(more > 0 ? Message.translation("customaffordances.message.on_shelf_more").param("items", items).param("more", more)
            : Message.translation("customaffordances.message.on_shelf").param("items", items));
    }

    /** One message; text of several lines (an inscription) goes line by line, each a key or text. */
    static void to(PlayerRef p, String keyOrText) {
        if (p == null || keyOrText == null || keyOrText.isEmpty()) return;
        if (keyOrText.indexOf('\n') < 0) {
            p.sendMessage(message(keyOrText));
            return;
        }
        // Several lines (a rule's text, or the steps of each): one message each; a key with its items is one line.
        for (String line : keyOrText.split("\n")) if (!line.isEmpty()) p.sendMessage(message(line));
    }

    static void to(Store<EntityStore> store, Ref<EntityStore> ref, String keyOrText) {
        try {
            to(store.getComponent(ref, PlayerRef.getComponentType()), keyOrText);
        } catch (RuntimeException e) {
            // not a player
        }
    }

    /** At most once every 3 s per player and message: denials that would repeat with every swing. */
    static void throttled(PlayerRef p, String keyOrText) {
        if (p == null || keyOrText == null) return;
        long now = System.currentTimeMillis();
        String k = p.getUuid() + "|" + keyOrText;
        Long last = LAST.get(k);
        if (last != null && now - last < 3000) return;
        LAST.put(k, now);
        to(p, keyOrText);
    }
}
