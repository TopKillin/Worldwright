package com.example.worldwright.travel;

import com.example.worldwright.WorldwrightMod;
import com.example.worldwright.api.AnchorStateChangedEvent;
import com.example.worldwright.chronicle.Chronicle;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;

import javax.annotation.Nullable;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * The latest thing that happened at each anchor in one dimension, for travelers to tell: founded, upgraded, raided,
 * captured, ruined or reclaimed. Only the latest is kept; the chronicle has the rest.
 */
@EventBusSubscriber(modid = WorldwrightMod.MODID)
public final class News extends SavedData {
    public static final String FILE = "worldwright_news";
    /** The kinds of change worth telling. */
    static final Set<String> TOLD = Set.of(Chronicle.FOUND, Chronicle.UPGRADE, Chronicle.RAID, Chronicle.CAPTURE, Chronicle.RAZE,
            Chronicle.RECLAIM);

    /**
     * @param type    a chronicle type, such as "capture"
     * @param tick    when it happened
     * @param faction who did it, or ""
     * @param from    who lost something, or ""
     */
    public record Item(String type, long tick, String faction, String from) {}

    private final Map<String, Item> latest = new HashMap<>();

    public static News get(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(new Factory<>(News::new, News::load), FILE);
    }

    @Nullable
    public Item latest(String anchor) {
        return latest.get(anchor);
    }

    public void record(String anchor, Item item) {
        latest.put(anchor, item);
        setDirty();
    }

    public void forget(String anchor) {
        if (latest.remove(anchor) != null) setDirty();
    }

    @SubscribeEvent
    static void anchorChanged(AnchorStateChangedEvent event) {
        News news = get(event.level());
        String anchor = event.anchor().id();
        if (event.type().equals(Chronicle.ANCHOR_REMOVED)) {
            news.forget(anchor);
        } else if (TOLD.contains(event.type())) {
            news.record(anchor, new Item(event.type(), event.level().getGameTime(),
                    event.faction() == null ? "" : event.faction(), event.from() == null ? "" : event.from()));
        }
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        latest.forEach((anchor, item) -> {
            CompoundTag entry = new CompoundTag();
            entry.putString("type", item.type());
            entry.putLong("tick", item.tick());
            entry.putString("faction", item.faction());
            entry.putString("from", item.from());
            tag.put(anchor, entry);
        });
        return tag;
    }

    static News load(CompoundTag tag, HolderLookup.Provider registries) {
        News news = new News();
        for (String anchor : tag.getAllKeys()) {
            CompoundTag entry = tag.getCompound(anchor);
            news.latest.put(anchor, new Item(entry.getString("type"), entry.getLong("tick"), entry.getString("faction"), entry.getString("from")));
        }
        return news;
    }
}
