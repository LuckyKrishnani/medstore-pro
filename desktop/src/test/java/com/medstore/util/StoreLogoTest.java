package com.medstore.util;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class StoreLogoTest {

    @Test
    void builtInLogoIsAPngAndBecomesADataUri() throws Exception {
        try (var in = StoreLogo.class.getResourceAsStream(StoreLogo.BUILT_IN)) {
            assertNotNull(in, "logo bundled in the app");
            byte[] b = in.readAllBytes();
            assertEquals((byte) 0x89, b[0]);
            assertEquals('P', b[1]);
        }
        assertTrue(StoreLogo.dataUri().startsWith("data:image/png;base64,"));
    }

    @Test
    void blankServerValuesDoNotWipeThisPcsCopy() {
        assertFalse(StoreInfo.apply(null));
        assertFalse(StoreInfo.apply(Map.of("store_name", " ", "store_phone", "")));
    }
}
