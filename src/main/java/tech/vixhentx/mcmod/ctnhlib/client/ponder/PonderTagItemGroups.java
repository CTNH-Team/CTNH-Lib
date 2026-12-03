package tech.vixhentx.mcmod.ctnhlib.client.ponder;

import net.createmod.ponder.api.registration.PonderTagRegistrationHelper;
import net.createmod.ponder.foundation.PonderIndex;
import net.createmod.ponder.foundation.PonderTag;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ItemLike;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class PonderTagItemGroups {

    private static final Map<ResourceLocation, Set<Group>> GROUPS = new HashMap<>();

    private PonderTagItemGroups() {}

    /**
     * Group associated items in a Ponder category. The first eligible item is shown first.
     * This does not register scenes or change category membership.
     */
    public static void addGroup(ResourceLocation ponderTag, Iterable<? extends ItemLike> items) {
        var distinct = new LinkedHashSet<ResourceLocation>();
        for (var item : items) {
            if (item.asItem() != Items.AIR) {
                distinct.add(BuiltInRegistries.ITEM.getKey(item.asItem()));
            }
        }
        if (distinct.size() > 1) {
            addGroup(ponderTag, new Group(List.copyOf(distinct), List.of()));
        }
    }

    /**
     * Add the current members of an item tag to a Ponder category and group them into one entry.
     * Call inside {@code registerTags}; scene registration is separate.
     */
    public static void addItemTagGroup(PonderTagRegistrationHelper<ResourceLocation> helper,
                                       ResourceLocation ponderTag, TagKey<Item> itemTag) {
        var group = new Group(List.of(), List.of(itemTag));
        var category = helper.addToTag(ponderTag);
        CTNHPonderItemTags.components(group.items(), group.tags()).forEach(category::add);
        addGroup(ponderTag, group);
    }

    private static void addGroup(ResourceLocation ponderTag, Group group) {
        GROUPS.computeIfAbsent(ponderTag, ignored -> new LinkedHashSet<>()).add(group);
    }

    public static Set<ResourceLocation> collapse(PonderTag tag, Set<ResourceLocation> entries,
                                                 Map<Item, List<ItemStack>> variants) {
        variants.clear();
        var groups = GROUPS.get(tag.getId());
        if (groups == null) {
            return entries;
        }

        var displayed = new LinkedHashSet<>(entries);
        var scenes = PonderIndex.getSceneAccess();
        var main = tag.getMainItem().getItem();
        for (var group : groups) {
            var eligible = new ArrayList<Item>();
            for (var id : CTNHPonderItemTags.components(group.items(), group.tags())) {
                if (displayed.contains(id) && scenes.doScenesExistForId(id)) {
                    BuiltInRegistries.ITEM.getOptional(id)
                            .filter(item -> item != main && !variants.containsKey(item))
                            .ifPresent(eligible::add);
                }
            }
            if (eligible.size() > 1) {
                variants.put(eligible.get(0), eligible.stream().map(Item::getDefaultInstance).toList());
                for (int i = 1; i < eligible.size(); i++) {
                    displayed.remove(BuiltInRegistries.ITEM.getKey(eligible.get(i)));
                }
            }
        }
        return displayed;
    }

    private record Group(List<ResourceLocation> items, List<TagKey<Item>> tags) {}
}
