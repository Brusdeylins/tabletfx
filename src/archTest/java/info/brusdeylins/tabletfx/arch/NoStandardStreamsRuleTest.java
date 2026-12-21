/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx.arch;

import static com.tngtech.archunit.library.GeneralCodingRules.NO_CLASSES_SHOULD_ACCESS_STANDARD_STREAMS;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

/**
 * Architecture rule: no access to {@code System.out} / {@code System.err} or {@code Throwable.printStackTrace()}.
 * <p>
 * Every output goes through the Log4j2 logger: a direct stream bypasses log levels, formatting and the host's log
 * configuration. Uses the predefined rule of {@link com.tngtech.archunit.library.GeneralCodingRules}; TabletFX
 * starts clean, so the rule holds without a freeze store.
 *
 * @since 0.1.0
 */
@AnalyzeClasses(packages = "info.brusdeylins.tabletfx", importOptions = ImportOption.DoNotIncludeTests.class)
public class NoStandardStreamsRuleTest
{

    @ArchTest
    static final ArchRule no_standard_streams = NO_CLASSES_SHOULD_ACCESS_STANDARD_STREAMS
            .because("standard streams bypass the Log4j2 logger; use the configured logger so "
                    + "output respects log levels, formatting and aggregation pipelines.");
}
