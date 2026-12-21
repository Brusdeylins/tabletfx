/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx.arch;

import static com.tngtech.archunit.base.DescribedPredicate.describe;
import static com.tngtech.archunit.base.DescribedPredicate.not;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.fields;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaField;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import info.brusdeylins.tabletfx.TabletPane;
import org.apache.logging.log4j.Logger;

/**
 * Architecture rule: the window state of the tab bar belongs to its window group, not to the JVM.
 * <p>
 * {@link TabletPane} declares no static field but its logger — the windows of a group and the grace
 * window after a display change live in the group's {@code DisplaySupport}, otherwise two groups see
 * each other's windows. So does {@code ConfigurationPersistenceManager}: each group owns one, so a group
 * never writes another group's windows into its store. {@code WindowPlacementTracker} does not depend on
 * {@code TabletPane}, so the placement of a window stays testable without a tab bar. The tab bar reads the
 * pointer and the screens through JavaFX only — the first AWT use on the FX thread freezes it for seconds
 * on macOS.
 *
 * @since 0.1.0
 */
@AnalyzeClasses(packages = "info.brusdeylins.tabletfx", importOptions = ImportOption.DoNotIncludeTests.class)
public class TabWindowStateRuleTest
{

    @ArchTest
    static final ArchRule tablet_pane_has_no_static_state = fields()
            .that().areDeclaredIn(TabletPane.class)
            .and().areStatic()
            .should().haveRawType(Logger.class)
            .because("window state is per window group (DisplaySupport) — a JVM-global field "
                    + "lets two groups see each other's windows.");


    /* a final constant of a primitive or String type holds no state */
    private static final DescribedPredicate<JavaField> constant = describe(
            "final constants of a primitive or String type",
            (field) -> field.getModifiers().contains(JavaModifier.FINAL)
                    && (field.getRawType().isPrimitive() || field.getRawType().isEquivalentTo(String.class)));


    @ArchTest
    static final ArchRule persistence_manager_has_no_static_state = fields()
            .that().areDeclaredInClassesThat()
            .haveNameMatching("info\\.brusdeylins\\.tabletfx\\.ConfigurationPersistenceManager(\\$.*)?")
            .and().areStatic()
            .and().doNotHaveModifier(JavaModifier.SYNTHETIC)
            .and(not(constant))
            .should().haveRawType(Logger.class)
            .because("pending window configurations are per window group (DisplaySupport) — a JVM-global "
                    + "manager writes one group's windows into another group's store.");


    @ArchTest
    static final ArchRule window_placement_tracker_is_independent_of_the_tab_pane = noClasses()
            .that().haveNameMatching("info\\.brusdeylins\\.tabletfx\\.WindowPlacementTracker(\\$.*)?")
            .should().dependOnClassesThat().haveFullyQualifiedName(TabletPane.class.getName())
            .because("the placement of a window is tested and reused without a tab pane.");


    /* the names the regexes above match — a stale one would check nothing */
    @ArchTest
    static final ArchRule named_classes_exist = NamedClasses.exist("info.brusdeylins.tabletfx.WindowPlacementTracker",
            "info.brusdeylins.tabletfx.ConfigurationPersistenceManager");


    @ArchTest
    static final ArchRule tab_bar_does_not_use_awt = noClasses()
            .that().resideInAPackage("info.brusdeylins.tabletfx..")
            .should().dependOnClassesThat().resideInAPackage("java.awt..")
            .because("the first AWT use on the FX thread loads the native AWT libraries and freezes the FX "
                    + "thread for seconds on macOS — the tab bar reads the pointer and the screens through JavaFX.");
}
