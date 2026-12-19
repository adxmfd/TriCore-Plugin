package com.tricore.item;

import org.bukkit.inventory.ItemStack;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The id → {@link CustomItemDef} registry: the one place custom items are looked up for {@code /give}, loot
 * rolls, and recipes ({@code dungeons-design.md} §2). Backed by {@link CustomItemFactory} for building and
 * PDC identity resolution.
 *
 * <p>Phase-0 skeleton: register/resolve/build are functional (so ids can round-trip in tests); Phase 1 fills
 * it with every canon inert id (materials, keys, templates, utilities) loaded from config.
 */
public final class CustomItemRegistry {

    private final CustomItemFactory factory;
    private final Map<String, CustomItemDef> defs = new LinkedHashMap<>();

    public CustomItemRegistry(CustomItemFactory factory) {
        this.factory = factory;
    }

    /** Register (or replace) a definition. Returns the def for chaining. */
    public CustomItemDef register(CustomItemDef def) {
        defs.put(def.id(), def);
        return def;
    }

    /** @return the def for {@code id}, or null if unregistered. */
    public CustomItemDef get(String id) {
        return id == null ? null : defs.get(id);
    }

    public boolean contains(String id) {
        return id != null && defs.containsKey(id);
    }

    /** All registered definitions, in registration order (unmodifiable). */
    public Collection<CustomItemDef> all() {
        return Collections.unmodifiableCollection(defs.values());
    }

    public int size() {
        return defs.size();
    }

    /** Build a fresh stack for the registered id, or null if unknown. */
    public ItemStack create(String id) {
        return create(id, 1);
    }

    /** Build a fresh stack of {@code amount} for the registered id, or null if unknown. */
    public ItemStack create(String id, int amount) {
        CustomItemDef def = get(id);
        return def == null ? null : factory.create(def, amount);
    }

    /** Resolve a stack back to its registered def by PDC identity, or null if it isn't a registered item. */
    public CustomItemDef resolve(ItemStack stack) {
        return get(factory.itemId(stack));
    }

    public CustomItemFactory factory() {
        return factory;
    }
}
