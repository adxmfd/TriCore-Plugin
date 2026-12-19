package com.tricore.rpg.ability;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The {@code ability_id} → {@link Ability} registry. The dispatcher resolves the ability an item grants (from its
 * {@code ability_id} PDC) through here; the tome system validates compatibility through here. One instance per
 * {@link com.tricore.rpg.RpgModule}.
 */
public final class AbilityRegistry {

    private final Map<String, Ability> abilities = new LinkedHashMap<>();

    /** Register (or replace) an ability by its {@link Ability#id()}. Returns it for chaining. */
    public Ability register(Ability ability) {
        abilities.put(ability.id(), ability);
        return ability;
    }

    /** @return the ability with {@code id}, or null if none. */
    public Ability get(String id) {
        return id == null ? null : abilities.get(id);
    }

    public boolean contains(String id) {
        return id != null && abilities.containsKey(id);
    }

    /** All registered abilities, in registration order (unmodifiable). */
    public Collection<Ability> all() {
        return Collections.unmodifiableCollection(abilities.values());
    }

    public int size() {
        return abilities.size();
    }
}
