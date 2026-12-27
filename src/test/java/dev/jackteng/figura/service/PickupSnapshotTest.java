package dev.jackteng.figura.service;

import dev.jackteng.figura.dto.CheckoutPayloads.PickupContact;
import org.junit.jupiter.api.Test;
import java.util.HashSet;

import static org.junit.jupiter.api.Assertions.*;

class PickupSnapshotTest {
    @Test void everyStoreProvidesConsistentDestination() {
        var ids = new HashSet<String>();
        for (var store : ShippingService.TEST_STORES) {
            assertTrue(ids.add(store.storeId()));
            assertTrue(store.address().startsWith(store.city() + store.district()));
            var dest = CheckoutService.pickupSnapshot("owner", "group", new PickupContact(" 王小明 ", "0900000000"), store);
            assertEquals("owner", dest.getCustomerId());
            assertEquals("group", dest.getId());
            assertEquals("王小明", dest.getRecipientName());
            assertTrue(dest.getStreet().length() <= 200);
            assertTrue(dest.getStreet().contains(store.storeId()));
            assertTrue((dest.getCity() + dest.getDistrict() + dest.getStreet()).startsWith(store.address()));
        }
    }
}
