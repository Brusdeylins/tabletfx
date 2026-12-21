/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx.arch;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.fields;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import org.apache.logging.log4j.Logger;

/**
 * Architecture rule: Log4j2 {@link Logger} fields MUST be {@code private static final}.
 * <p>
 * Prevents leaky instance loggers and refactoring accidents (a renamed class keeping a foreign logger) and keeps
 * every logger lookup out of the hot path. The convention in the code is:
 *
 * <pre>{@code
 * private static final Logger log = LogManager.getLogger(MethodHandles.lookup().lookupClass());
 * }</pre>
 *
 * @since 0.1.0
 */
@AnalyzeClasses(packages = "info.brusdeylins.tabletfx", importOptions = ImportOption.DoNotIncludeTests.class)
public class LoggerFieldRuleTest
{

    @ArchTest
    static final ArchRule logger_fields_must_be_private_static_final = fields()
            .that().haveRawType(Logger.class)
            .should().bePrivate()
            .andShould().beStatic()
            .andShould().beFinal()
            .because("Logger fields are conventionally private static final to avoid leaky "
                    + "instance loggers and refactor accidents (class-name drift).");
}
