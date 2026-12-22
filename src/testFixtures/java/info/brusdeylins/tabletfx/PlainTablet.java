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
 * Shared fixture of the tab-bar restore tests: a tablet with a trivial UI and no data path,
 * and the factory that creates it.
 *
 * @author Matthias Brusdeylins
 * @since 0.1.0
 */
public final class PlainTablet extends AbstractTablet
{

    @Override
    public void createUI(Tab tab)
    {
        tab.setContent(new Label("content"));
    }


    /** Two registered types; the icon names its type, so the restored icon can be checked. */
    public static final class Factory implements TabletFactory
    {
        /* The type whose instance creation throws, or null when every type creates. */
        private final String failingType;


        /** A factory that creates every type. */
        public Factory()
        {
            this(null);
        }


        /** A factory whose instance creation throws for {@code failingType}. */
        public Factory(String failingType)
        {
            this.failingType = failingType;
        }


        @Override
        public Tablet createTablet(String type)
        {
            if (type.equals(failingType))
                throw new IllegalStateException("instance creation failed for " + type);
            return new PlainTablet();
        }


        @Override
        public Node createIcon(String type)
        {
            return new Label(type);
        }


        @Override
        public boolean isRegistered(String type)
        {
            return Set.of("chart", "help").contains(type);
        }
    }
}
