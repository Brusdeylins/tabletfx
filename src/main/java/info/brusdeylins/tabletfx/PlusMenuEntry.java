/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

/**
 * An entry of the plus tab's menu: it opens a tablet of its type.
 *
 * @author Matthias Brusdeylins
 */
public final class PlusMenuEntry
{

    private final String type;
    private final String title;

    private PlusMenuEntry(String type, String title)
    {
        this.type = type;
        this.title = title;
    }


    /**
     * An entry for {@code type} — the arguments in the order of {@link TabletPane#openTablet(String, String)}.
     *
     * @param type  the type of the tablet, as its {@link TabletFactory} knows it
     * @param title the title of the entry and of the tab it opens
     * @return the entry
     * @throws IllegalArgumentException if an argument is null or blank
     * @since 0.9.0
     */
    public static PlusMenuEntry of(String type, String title)
    {
        if (type == null || type.isBlank())
            throw new IllegalArgumentException("Type cannot be null or empty");
        if (title == null || title.isBlank())
            throw new IllegalArgumentException("Title cannot be null or empty");
        return new PlusMenuEntry(type.trim(), title.trim());
    }


    /** Returns the type of the tablet the entry opens. */
    public String type()
    {
        return type;
    }


    /** Returns the title of the entry and of the tab it opens. */
    public String title()
    {
        return title;
    }
}
