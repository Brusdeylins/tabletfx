/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

public class PlusMenuEntry
{

    private final String title;
    private final String appType;

    /**
     * Constructor for the PlusMenuEntry.
     *
     * @param icon    the icon for the menu entry, can ba any Graphic (e.g., FontIcon)
     * @param title   the title of the menu entry, which is displayed in the menu
     * @param appType the type of application this entry represents for the application factory
     */
    public PlusMenuEntry(String title, String appType)
    {

        if (title == null || title.trim().isEmpty()) {
            throw new IllegalArgumentException("Title cannot be null or empty");
        }
        if (appType == null || appType.trim().isEmpty()) {
            throw new IllegalArgumentException("AppType cannot be null or empty");
        }
        this.title = title.trim();
        this.appType = appType.trim();
    }


    /**
     * Gets the title of the menu entry.
     *
     * @return the title of the menu entry
     */
    public String getTitle()
    {
        return title;
    }


    /**
     * Gets the application type of the menu entry.
     *
     * @return the application type of the menu entry
     */
    public String getAppType()
    {
        return appType;
    }
}
