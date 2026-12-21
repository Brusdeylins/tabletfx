/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx.arch;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;


/**
 * Architecture rule: the layout store grows no more past 1,500 lines — it had reached 1,983, its id
 * registry mixed with the tablets' property accessors of all three scopes, which live in {@code LayoutProperties}
 * since.
 *
 * <p>
 * A source scan, because ArchUnit reads bytecode and never counts lines.
 *
 * @since 0.1.0
 */
public class LayoutStoreSizeRuleTest
{
    private static final Path LAYOUT_STORE = Path.of("src/main/java/info/brusdeylins/tabletfx/LayoutStore.java");

    /* The hard bound, in lines as wc -l counts them. */
    private static final int MAX_LINES = 1_500;


    @Test
    void layoutStoreStaysWithinTheBound() throws IOException
    {
        assertThat(LAYOUT_STORE).isRegularFile();
        int lines = Files.readAllLines(LAYOUT_STORE, StandardCharsets.UTF_8).size();
        assertThat(lines).as("LayoutStore.java stays within %d lines", MAX_LINES).isLessThanOrEqualTo(
                MAX_LINES);
    }
}
