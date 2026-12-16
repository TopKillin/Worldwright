package com.example.worldwright;

import com.mojang.serialization.Codec;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;

import java.util.function.Supplier;

/** Extra data on players, through NeoForge's data attachments. */
public final class ModAttachments {
    public static final DeferredRegister<AttachmentType<?>> ATTACHMENT_TYPES =
            DeferredRegister.create(NeoForgeRegistries.ATTACHMENT_TYPES, WorldwrightMod.MODID);

    /** The id of the faction a player sides with, or "" for none. Saved, also after dying. */
    public static final Supplier<AttachmentType<String>> PLEDGE = ATTACHMENT_TYPES.register("pledge",
            () -> AttachmentType.builder(() -> "").serialize(Codec.STRING).copyOnDeath().build());

    private ModAttachments() {}
}
