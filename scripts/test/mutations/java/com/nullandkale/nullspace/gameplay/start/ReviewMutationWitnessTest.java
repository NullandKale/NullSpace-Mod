package com.nullandkale.nullspace.gameplay.start;

import com.nullandkale.nullspace.model.galaxy.GalaxyPlan;
import com.nullandkale.nullspace.model.galaxy.LocalSpaces;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class ReviewMutationWitnessTest {
    @Test void mutatedSelectionActuallyDiffersFromTheDocumentedOrder() {
        var location = StartPlanets.class.getProtectionDomain().getCodeSource().getLocation();
        assertTrue(location.toString().contains("mutant-classes"), "Must load mutation: " + location);
        int different = 0;
        String example = "";
        for (long seed = 1; seed <= 300; seed++) {
            var galaxy = GalaxyPlan.generate(seed);
            var distance = new HashMap<GalaxyPlan.Body, Double>();
            for (var system : galaxy.systems())
                for (var body : system.bodies())
                    distance.put(body, GalaxyPlan.distance(galaxy.systems().getFirst(), system));
            for (var choice : StartPlanets.CHOICES) {
                if (choice.equals("random") || choice.equals("terra")) continue;
                var expected = distance.keySet().stream()
                    .filter(b -> b.landable() && !b.id().equals(LocalSpaces.HOME) && b.type().name().equalsIgnoreCase(choice))
                    .min(Comparator.comparingDouble((GalaxyPlan.Body b) -> distance.get(b))
                        .thenComparing(GalaxyPlan.Body::moon)
                        .thenComparingDouble(GalaxyPlan.Body::orbitRadius)
                        .thenComparing(GalaxyPlan.Body::id));
                var actual = StartPlanets.find(galaxy, choice);
                if (!expected.equals(actual)) {
                    different++;
                    if (example.isEmpty()) example = "seed=" + seed + " choice=" + choice + " expected=" + expected.get().id() + " actual=" + actual.get().id();
                }
            }
        }
        System.out.println("REVIEW_MUTATION_WITNESS: " + different + " wrong selections; " + example);
        assertTrue(different > 0, "The mutant must produce a real behavioral difference");
    }
}
