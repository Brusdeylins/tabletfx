/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

import static com.tngtech.archunit.base.DescribedPredicate.describe;
import static com.tngtech.archunit.base.DescribedPredicate.not;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.fields;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.GeneralCodingRules.NO_CLASSES_SHOULD_ACCESS_STANDARD_STREAMS;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaField;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import java.lang.System.Logger;

/**
 * The architecture rules: what neither the compiler nor another test notices.
 *
 * @author Matthias Brusdeylins
 * @since 0.9.0
 */
@AnalyzeClasses(packages = "info.brusdeylins.tabletfx", importOptions = {ImportOption.DoNotIncludeTests.class,
        ImportOption.DoNotIncludeGradleTestFixtures.class})
class ArchitectureTest
{

    /** A further public type is a promise to every host, so it is added here on purpose. */
    @ArchTest
    static void onlyTheApiIsPublic(JavaClasses classes)
    {
        assertThat(classes.stream()
                .filter((type) -> type.isTopLevelClass() && type.getModifiers().contains(JavaModifier.PUBLIC))
                .map(JavaClass::getSimpleName))
                .containsExactlyInAnyOrder("AbstractTablet", "ConfigNotFoundException", "ConfigStore",
                        "FileConfigStore", "PlusMenuEntry", "SplitLayout", "StartupObserver", "Tablet",
                        "TabletConfig", "TabletEnvironment", "TabletFactory", "TabletPane", "TabletRegistry");
    }


    @ArchTest
    static final ArchRule storageIsIndependentOfJavaFx = noClasses()
            .that().belongToAnyOf(ConfigStore.class, FileConfigStore.class, LayoutStore.class, LayoutProperties.class,
                    TabletConfig.class)
            .should().transitivelyDependOnClassesThat().resideInAPackage("javafx..")
            .because("the configuration is read, written and tested without the FX toolkit.");


    @ArchTest
    static final ArchRule neitherAwtNorInternalJavaFx = noClasses()
            .should().dependOnClassesThat().resideInAnyPackage("java.awt..", "com.sun..")
            .because("the first AWT use on the FX thread freezes it for seconds on macOS, and internal JavaFX classes "
                    + "are closed to an application on the module path.");


    /* a final constant of a primitive or String type holds no state */
    private static final DescribedPredicate<JavaField> CONSTANT = describe("constants",
            (field) -> field.getModifiers().contains(JavaModifier.FINAL)
                    && (field.getRawType().isPrimitive() || field.getRawType().isEquivalentTo(String.class)));


    @ArchTest
    static final ArchRule windowStateBelongsToItsGroup = fields()
            .that().areDeclaredInClassesThat().belongToAnyOf(TabletPane.class, ConfigurationPersistenceManager.class)
            .and().areStatic().and().doNotHaveModifier(JavaModifier.SYNTHETIC).and(not(CONSTANT))
            .should().haveRawType(Logger.class)
            .because("two window groups in one JVM never see each other's windows.");


    @ArchTest
    static final ArchRule windowPlacementIsIndependentOfTheTabs = noClasses()
            .that().belongToAnyOf(WindowPlacementTracker.class)
            .should().dependOnClassesThat().belongToAnyOf(TabletPane.class)
            .because("the placement of a window is followed and tested without its tabs.");


    @ArchTest
    static final ArchRule loggersArePrivateStaticFinal = fields()
            .that().haveRawType(Logger.class)
            .should().bePrivate().andShould().beStatic().andShould().beFinal()
            .because("a logger is looked up once per class and named after it.");


    @ArchTest
    static final ArchRule noStandardStreams = NO_CLASSES_SHOULD_ACCESS_STANDARD_STREAMS
            .because("they bypass the logging of the host.");
}
