package world.thearchive.wdl.testsupport;

import static org.junit.jupiter.api.Assertions.assertNotNull;

import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.chunk.PalettedContainerFactory;
import org.junit.jupiter.api.Test;

/**
 * Hard acceptance test for the headless registry harness.
 *
 * <p>Proves two things at once: (1) the {@code common} TEST classpath carries real
 * {@code net.minecraft.*} classes AND the bundled vanilla data (the biome JSONs), and
 * (2) {@link TestRegistries#frozen()} reproduces vanilla's WorldLoader bootstrap closely
 * enough that the dynamic {@code BIOME} registry is populated. The two assertions are
 * exactly the calls {@link PalettedContainerFactory#create(RegistryAccess)} itself makes
 * ({@code lookupOrThrow(BIOME).getOrThrow(PLAINS)}), so this is the real precondition for
 * the chunk codec, not a proxy for it.
 */
class RegistriesSmokeTest {
    @Test
    void buildsBiomeRegistryAndFactory() {
        RegistryAccess.Frozen reg = TestRegistries.frozen();

        // PLAINS present in the dynamic BIOME registry, else getOrThrow throws.
        assertNotNull(reg.lookupOrThrow(Registries.BIOME).getOrThrow(Biomes.PLAINS));

        // The same factory the 1.21.11 chunk codec uses (Level.palettedContainerFactory()).
        assertNotNull(PalettedContainerFactory.create(reg));
    }
}
