package dev.jackteng.figura.service;

import dev.jackteng.figura.dto.CheckoutPayloads.PickupContact;
import org.junit.jupiter.api.Test;
import java.util.HashSet;

import static org.junit.jupiter.api.Assertions.*;

class PickupSnapshotTest {
    @Test void keepsLastGoodSnapshot(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) throws Exception {
        var file = dir.resolve("pickup.json");
        var catalog = new PickupCatalog(file.toString(),new com.fasterxml.jackson.databind.ObjectMapper());
        assertTrue(catalog.snapshot().directory().stores().isEmpty());
        var original = java.nio.file.Files.readString(java.nio.file.Path.of("src/test/resources/pickup.json"));
        java.nio.file.Files.writeString(file,original);
        var first = catalog.snapshot();
        assertEquals(3,first.byId().size());
        java.nio.file.Files.writeString(file,"{");
        assertSame(first,catalog.snapshot());
        java.nio.file.Files.writeString(file,original.replace("TEST-711-001","changed-001"));
        assertTrue(catalog.store("changed-001").isPresent());
        assertTrue(catalog.store("TEST-711-001").isEmpty());
        java.nio.file.Files.delete(file);
        assertTrue(catalog.store("changed-001").isPresent());
    }

    @Test void everyStoreProvidesConsistentDestination() {
        var ids = new HashSet<String>();
        var catalog = new PickupCatalog("src/test/resources/pickup.json",new com.fasterxml.jackson.databind.ObjectMapper());
        assertEquals(3,catalog.snapshot().directory().stores().size());
        for (var store : catalog.snapshot().directory().stores()) {
            assertTrue(ids.add(store.storeId()));
            assertTrue(store.address().startsWith(store.city() + store.district()));
            var dest = CheckoutService.pickupSnapshot("owner", "group", new PickupContact(" 王小明 ", "0900000000"), store);
            assertEquals("owner", dest.getCustomerId());
            assertEquals("group", dest.getId());
            assertEquals("王小明", dest.getRecipientName());
            assertTrue(dest.getStreet().length() <= 200);
            assertTrue(dest.getStreet().contains(store.osmId()));
            assertTrue((dest.getCity() + dest.getDistrict() + dest.getStreet()).startsWith(store.address()));
        }
    }
}
