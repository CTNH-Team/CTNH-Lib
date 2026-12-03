package tech.vixhentx.mcmod.ctnhlib.client.ponder;

import com.gregtechceu.gtceu.GTCEu;

import net.createmod.ponder.api.registration.MultiSceneBuilder;
import net.createmod.ponder.api.registration.PonderSceneRegistrationHelper;
import net.createmod.ponder.foundation.PonderIndex;
import net.createmod.ponder.foundation.ui.PonderIndexScreen;
import net.createmod.ponder.foundation.ui.PonderTagScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.core.HolderSet;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.event.TagsUpdatedEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import tech.vixhentx.mcmod.ctnhlib.CTNHLib;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

@Mod.EventBusSubscriber(modid = CTNHLib.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
public final class CTNHPonderItemTags {

    private static final Map<TagKey<Item>, List<ResourceLocation>> MEMBERS = new HashMap<>();
    private static Registry<Item> syncedItems;

    private CTNHPonderItemTags() {}

    /**
     * Use in {@code registerScenes}. The anchor is only registered during language datagen;
     * at runtime the scene is attached solely to the synchronized tag members.
     */
    public static MultiSceneBuilder forItemTags(PonderSceneRegistrationHelper<ResourceLocation> helper,
                                                ResourceLocation datagenAnchor, List<TagKey<Item>> tags) {
        return helper.forComponents(GTCEu.isDataGen() ? List.of(datagenAnchor) : components(List.of(), tags));
    }

    /**
     * Merge explicit components with the current item tags. Call inside Ponder registration
     * callbacks, not during static initialization, so rebuilding the index sees new members.
     */
    public static List<ResourceLocation> components(Iterable<ResourceLocation> explicit, List<TagKey<Item>> tags) {
        var result = new LinkedHashSet<ResourceLocation>();
        explicit.forEach(result::add);
        if (!GTCEu.isDataGen()) {
            for (var tag : tags) {
                result.addAll(MEMBERS.computeIfAbsent(tag, CTNHPonderItemTags::resolve));
            }
        }
        return List.copyOf(result);
    }

    @SubscribeEvent
    public static void onTagsUpdated(TagsUpdatedEvent event) {
        if (event.getUpdateCause() != TagsUpdatedEvent.UpdateCause.CLIENT_PACKET_RECEIVED) {
            return;
        }
        syncedItems = event.getRegistryAccess().registry(Registries.ITEM).orElse(null);
        if (refreshMembers()) {
            PonderIndex.reload();
            var minecraft = Minecraft.getInstance();
            // Old widgets may still link to scenes that disappeared from the rebuilt index.
            if (minecraft.screen instanceof PonderTagScreen || minecraft.screen instanceof PonderIndexScreen) {
                var window = minecraft.getWindow();
                minecraft.screen.resize(minecraft, window.getGuiScaledWidth(), window.getGuiScaledHeight());
            }
        }
    }

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        syncedItems = null;
        if (refreshMembers()) {
            PonderIndex.reload();
        }
    }

    private static boolean refreshMembers() {
        boolean changed = false;
        for (var entry : MEMBERS.entrySet()) {
            var members = resolve(entry.getKey());
            if (!entry.getValue().equals(members)) {
                entry.setValue(members);
                changed = true;
            }
        }
        return changed;
    }

    private static List<ResourceLocation> resolve(TagKey<Item> tag) {
        if (syncedItems == null) {
            return List.of();
        }
        return syncedItems.getTag(tag).stream()
                .flatMap(HolderSet::stream)
                .filter(holder -> holder.value() != Items.AIR)
                .flatMap(holder -> holder.unwrapKey().stream())
                .map(ResourceKey::location)
                .sorted()
                .toList();
    }
}
