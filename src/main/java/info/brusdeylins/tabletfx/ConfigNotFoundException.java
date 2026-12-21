/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

/**
 * Thrown when a configuration value is not set in the {@link ConfigStore}.
 *
 * @author Matthias Brusdeylins
 * @since 0.1.0
 */
public class ConfigNotFoundException extends Exception
{

    private static final long serialVersionUID = 1L;

    /**
     * Constructor with message
     *
     * @param message the error message
     */
    public ConfigNotFoundException(String message)
    {
        super(message);
    }
}
