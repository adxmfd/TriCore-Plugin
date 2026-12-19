package com.tricore.admin;

/**
 * One editable config entry rendered by {@link AdminGui}. A {@code TOGGLE} flips a boolean, a
 * {@code NUMBER} is nudged by click (optionally int-valued), {@code TEXT} is typed via a chat prompt, and
 * {@code ACTION} runs a one-off handler (e.g. "give an enchanted pickaxe") rather than editing config.
 */
public final class Setting {

    public enum Type { TOGGLE, NUMBER, TEXT, ACTION }

    public final String path;      // config key (or an action id for ACTION)
    public final String label;
    public final Type type;
    public final boolean intValued; // NUMBER only
    public final double min, max, step;

    private Setting(String path, String label, Type type, boolean intValued,
                    double min, double max, double step) {
        this.path = path;
        this.label = label;
        this.type = type;
        this.intValued = intValued;
        this.min = min;
        this.max = max;
        this.step = step;
    }

    public static Setting toggle(String path, String label) {
        return new Setting(path, label, Type.TOGGLE, false, 0, 0, 0);
    }

    public static Setting intN(String path, String label, int min, int max, int step) {
        return new Setting(path, label, Type.NUMBER, true, min, max, step);
    }

    public static Setting doubleN(String path, String label, double min, double max, double step) {
        return new Setting(path, label, Type.NUMBER, false, min, max, step);
    }

    public static Setting text(String path, String label) {
        return new Setting(path, label, Type.TEXT, false, 0, 0, 0);
    }

    public static Setting action(String id, String label) {
        return new Setting(id, label, Type.ACTION, false, 0, 0, 0);
    }
}
