/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

import java.util.Set;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.control.Tab;

/**
 * Shared fixture of the tab-bar restore tests: an application with a trivial UI and no data path,
 * and the factory that creates it.
 *
 * @author Matthias Brusdeylins
 * @since 0.5.5
 */
public final class PlainTabApp extends AbstractTablet
{

    @Override
    public void createUI(Tab tab)
    {
        tab.setContent(new Label("content"));
    }


    @Override
    public void onInit()
    {
    }


    @Override
    public void onDeinit(boolean appGettingDestroyed)
    {
    }


    @Override
    public void onDisplayChange()
    {
    }


    /** Two registered types; the icon names its type, so the restored icon can be checked. */
    public static final class Factory implements TabletFactory
    {
        /* The type whose instance creation throws, or null when every type creates. */
        private final String failingType;


        public Factory()
        {
            this(null);
        }


        public Factory(String failingType)
        {
            this.failingType = failingType;
        }


        @Override
        public Tablet createApplicationInstance(String applicationType)
        {
            if (applicationType.equals(failingType))
                throw new IllegalStateException("instance creation failed for " + applicationType);
            return new PlainTabApp();
        }


        @Override
        public Node createApplicationIcon(String applicationType)
        {
            return new Label(applicationType);
        }


        @Override
        public boolean isRegistered(String applicationType)
        {
            return Set.of("chart", "help").contains(applicationType);
        }
    }
}
