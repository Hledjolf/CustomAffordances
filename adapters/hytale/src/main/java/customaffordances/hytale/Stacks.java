package customaffordances.hytale;

import com.hypixel.hytale.server.core.inventory.ItemStack;
import customaffordances.core.json.Json;
import java.util.LinkedHashMap;
import java.util.Map;
import org.bson.BsonDocument;
import org.bson.json.JsonMode;
import org.bson.json.JsonWriterSettings;

/**
 * An item stack as text and back, whole: the game's own codec (id, count, durability, quality, metadata), written as
 * extended JSON so number types survive (section 26, "Holdings"). Our world state keeps the text as it is
 * and never re-reads its numbers.
 */
@SuppressWarnings("deprecation") // the game marks the plain codec calls and getMetadata deprecated, with no replacement yet
final class Stacks {
    private static final JsonWriterSettings EXACT = JsonWriterSettings.builder().outputMode(JsonMode.EXTENDED).build();
    private static final JsonWriterSettings PLAIN = JsonWriterSettings.builder().outputMode(JsonMode.RELAXED).build();

    private Stacks() {
    }

    static String encode(ItemStack s) {
        return ItemStack.CODEC.encode(s).asDocument().toJson(EXACT);
    }

    static ItemStack decode(String text) {
        return ItemStack.CODEC.decode(BsonDocument.parse(text));
    }

    /** The stack's metadata as plain data, for matching ({@code customaffordances.holds} "meta"); empty if none. */
    @SuppressWarnings("unchecked")
    static Map<String, Object> meta(ItemStack s) {
        BsonDocument d = s.getMetadata();
        if (d == null || d.isEmpty()) return new LinkedHashMap<>();
        Object o = Json.parse(d.toJson(PLAIN));
        return o instanceof Map ? (Map<String, Object>) o : new LinkedHashMap<>();
    }

    /** Same item, count, durability and metadata. */
    static boolean same(ItemStack a, ItemStack b) {
        if (a == null || b == null) return a == b;
        return a.getItemId().equals(b.getItemId()) && a.getQuantity() == b.getQuantity() && a.getDurability() == b.getDurability()
            && a.getMaxDurability() == b.getMaxDurability() && java.util.Objects.equals(md(a), md(b));
    }

    private static BsonDocument md(ItemStack s) {
        BsonDocument d = s.getMetadata();
        return d == null || d.isEmpty() ? null : d;
    }
}
