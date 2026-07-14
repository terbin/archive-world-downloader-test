package world.thearchive.wdl.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * The settings screen's layout, the single source the render walks: the four tabs, their sections, and each
 * section's ordered rows. Verified against the descriptor so the two never drift, and pinned on the two orderings
 * the render cannot re-derive from the descriptor (masters lead their gated sections) and the lone gamerule group.
 */
class SettingsLayoutTest {
    private static List<String> allRowKeys() {
        List<String> keys = new ArrayList<>();
        for (SettingsLayout.Tab tab : SettingsLayout.TABS) {
            for (SettingsLayout.Section section : tab.sections()) {
                keys.addAll(section.optionKeys());
            }
        }
        return keys;
    }

    @Test
    void theFourTabsAreInterfaceWorldDownloadDebugInOrder() {
        List<String> ids = new ArrayList<>();
        for (SettingsLayout.Tab tab : SettingsLayout.TABS) {
            ids.add(tab.id());
        }
        assertEquals(List.of("interface", "world", "download", "debug"), ids);
    }

    @Test
    void everyRowBindsToRealDescriptorOption() {
        for (String key : allRowKeys()) {
            ConfigSchema.option(key); // fails fast if the row names a key the descriptor does not carry
        }
    }

    @Test
    void everyDescriptorOptionHasExactlyOneRow() {
        List<String> rows = allRowKeys();
        Set<String> unique = new LinkedHashSet<>(rows);
        assertEquals(rows.size(), unique.size(), "no option is laid out twice");

        for (ConfigOption option : ConfigSchema.OPTIONS) {
            assertTrue(unique.contains(option.key()), option.key() + " must have a settings row");
        }
        assertEquals(ConfigSchema.OPTIONS.size(), unique.size(), "every option is a row");
    }

    @Test
    void exactlyOneSectionIsTheGameruleGroupAndItLeadsWithTheMaster() {
        SettingsLayout.Section gamerules = null;
        int count = 0;
        for (SettingsLayout.Tab tab : SettingsLayout.TABS) {
            for (SettingsLayout.Section section : tab.sections()) {
                if (section.isGameruleGroup()) {
                    gamerules = section;
                    count++;
                }
            }
        }
        assertEquals(1, count, "the dynamic curated game-rule rows attach to exactly one section");
        assertEquals("overrideGamerules", gamerules.optionKeys().get(0), "the master leads the gamerule section");
    }

    @Test
    void gatedSectionsLeadWithTheirMaster() {
        // The world-defaults master follows openInCreative in the descriptor's template order, yet its section
        // must render it first; the same holds for the outline master over the overlay rows.
        assertEquals("overrideWorldDefaults", sectionContaining("openInCreative").get(0),
                "the world-defaults master leads its section");
        assertEquals("renderUnsavedOutline", sectionContaining("outlineDistance").get(0),
                "the outline master leads the overlays section");
    }

    private static List<String> sectionContaining(String key) {
        for (SettingsLayout.Tab tab : SettingsLayout.TABS) {
            for (SettingsLayout.Section section : tab.sections()) {
                if (section.optionKeys().contains(key)) {
                    return section.optionKeys();
                }
            }
        }
        throw new AssertionError("no section contains " + key);
    }

    @Test
    void everyRowMasterBindsRealRowsToBooleanMasters() {
        for (Map.Entry<String, String> entry : SettingsLayout.ROW_MASTER.entrySet()) {
            ConfigSchema.option(entry.getKey()); // the gated row is a real option (of any value type)
            assertEquals(ConfigType.BOOLEAN, ConfigSchema.option(entry.getValue()).type(),
                    entry.getValue() + " gates rows, so it must be a boolean toggle");
        }
    }

    @Test
    void everyRowMasterPrecedesTheRowsItGates() {
        // A master need not lead a section, but it must render above every row it greys so the dependency
        // reads top down: the outline and HUD masters lead their sections, while the XaeroPlus master sits
        // mid-section directly above the single hue row it greys.
        List<String> order = allRowKeys();
        for (Map.Entry<String, String> entry : SettingsLayout.ROW_MASTER.entrySet()) {
            String gated = entry.getKey();
            String master = entry.getValue();
            int masterAt = order.indexOf(master);
            int gatedAt = order.indexOf(gated);
            assertTrue(masterAt >= 0 && masterAt < gatedAt,
                    master + " must be laid out above the row it greys (" + gated + ")");
        }
    }

    @Test
    void theXaeroPlusHueGreysWithItsOwnMasterNotTheOutlineMaster() {
        // The XaeroPlus saved-chunk highlight is independent of the in-world container outline: it sits in the
        // overlays section but greys with the XaeroPlus overlay master, while the outline rows grey with the
        // outline master.
        assertEquals("renderXaeroPlusOverlay", SettingsLayout.masterKey("xaeroPlusHighlightColor"),
                "the XaeroPlus hue greys with the XaeroPlus overlay master");
        assertEquals("renderUnsavedOutline", SettingsLayout.masterKey("outlineDistance"),
                "the outline rows grey with the outline master");
    }

    @Test
    void bothXaeroPlusRowsRequireXaeroPlusAndPlainRowsRequireNothing() {
        assertEquals("xaeroplus", SettingsLayout.requiredMod("renderXaeroPlusOverlay"));
        assertEquals("xaeroplus", SettingsLayout.requiredMod("xaeroPlusHighlightColor"));
        assertNull(SettingsLayout.requiredMod("renderUnsavedOutline"), "a plain row needs no mod to appear");
        for (String key : SettingsLayout.ROW_REQUIRED_MOD.keySet()) {
            ConfigSchema.option(key); // every install-gated key is a real descriptor option
        }
    }
}
