/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx.arch;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * The companion of a rule that names classes by string: a rule matching a name no class carries any more — after a
 * move or a rename — passes with nothing checked, so a stale name must fail on its own.
 *
 * @author Matthias Brusdeylins
 * @since 0.1.0
 */
final class NamedClasses
{

    private NamedClasses()
    {
    }


    /**
     * @param names fully qualified class names, a nested type by its binary name
     * @return a rule failing for every one of {@code names} no imported class carries
     */
    static ArchRule exist(String... names)
    {
        List<String> named = List.of(names);
        return classes().should(new ArchCondition<JavaClass>("be found for every one of " + named) {
            private Set<String> missing;


            @Override
            public void init(Collection<JavaClass> all)
            {
                missing = new TreeSet<>(named);
                for (JavaClass c : all)
                    missing.remove(c.getName());
            }


            @Override
            public void check(JavaClass item, ConditionEvents events)
            {
            }


            @Override
            public void finish(ConditionEvents events)
            {
                for (String name : missing)
                    events.add(SimpleConditionEvent.violated(name, name + " names no class"));
            }
        }).because("a rule naming a class by string checks nothing once that name is stale — it must fail instead");
    }
}
