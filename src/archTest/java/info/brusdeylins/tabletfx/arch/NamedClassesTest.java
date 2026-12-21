/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx.arch;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.lang.EvaluationResult;
import java.util.Map;
import org.junit.jupiter.api.Test;


/**
 * {@link NamedClasses}, the companion of a rule naming classes by string: it fails for a stale name, so such a rule
 * never passes with nothing checked.
 *
 * @author Matthias Brusdeylins
 * @since 0.1.0
 */
class NamedClassesTest
{
    private static final JavaClasses IMPORTED = new ClassFileImporter().importClasses(NamedClasses.class,
            Map.Entry.class);


    /** Every name an imported class carries passes, a nested type by its binary name included. */
    @Test
    void namesOfImportedClassesPass()
    {
        EvaluationResult result = NamedClasses.exist(NamedClasses.class.getName(), "java.util.Map$Entry")
                .evaluate(IMPORTED);

        assertThat(result.hasViolation()).as(result.getFailureReport().toString()).isFalse();
    }


    /** A name no imported class carries fails, and the failure names it. */
    @Test
    void aStaleNameFails()
    {
        String stale = "info.brusdeylins.tabletfx.arch.NoSuchClass";

        EvaluationResult result = NamedClasses.exist(NamedClasses.class.getName(), stale).evaluate(IMPORTED);

        assertThat(result.hasViolation()).isTrue();
        assertThat(result.getFailureReport().getDetails()).containsExactly(stale + " names no class");
    }
}
