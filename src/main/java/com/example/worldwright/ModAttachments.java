package com.example.worldwright;

import com.example.worldwright.director.Directed;
import com.mojang.serialization.Codec;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;

import java.util.function.Supplier;

/** Extra data on players and entities, through NeoForge's data attachments. */
public final class ModAttachments {
    public static final DeferredRegister<AttachmentType<?>> ATTACHMENT_TYPES =
            DeferredRegister.create(NeoForgeRegistries.ATTACHMENT_TYPES, WorldwrightMod.MODID);

    /** The id of the faction a player sides with, or "" for none. Saved, also after dying. */
    public static final Supplier<AttachmentType<String>> PLEDGE = ATTACHMENT_TYPES.register("pledge",
            () -> AttachmentType.builder(() -> "").serialize(Codec.STRING).copyOnDeath().build());

    /** On mobs and NPCs the director brought in: which anchor they belong to and what for. Saved with them. */
    public static final Supplier<AttachmentType<Directed>> DIRECTED = ATTACHMENT_TYPES.register("directed",
            () -> AttachmentType.builder(() -> Directed.NONE).serialize(Directed.CODEC).build());

    /** On a player: the anchors travelers told them about, and when the next traveler may come. Saved, also after dying. */
    public static final Supplier<AttachmentType<com.example.worldwright.travel.Rumours>> RUMOURS = ATTACHMENT_TYPES.register("rumours",
            () -> AttachmentType.builder(() -> com.example.worldwright.travel.Rumours.NONE)
                    .serialize(com.example.worldwright.travel.Rumours.CODEC).copyOnDeath().build());

    /** On a traveler: the game tick it leaves. Saved with it. */
    public static final Supplier<AttachmentType<Long>> TRAVELER = ATTACHMENT_TYPES.register("traveler",
            () -> AttachmentType.builder(() -> 0L).serialize(Codec.LONG).build());

    private ModAttachments() {}
}
