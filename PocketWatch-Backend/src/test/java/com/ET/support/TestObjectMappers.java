package com.ET.support;

import com.ET.config.JacksonConfig;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Builds the same ObjectMapper the application uses at runtime
 * (JacksonConfig's Jackson2ObjectMapperBuilder), so unit tests parse AI
 * responses exactly like production does.
 */
public final class TestObjectMappers {

    private TestObjectMappers() {
    }

    public static ObjectMapper production() {
        return new JacksonConfig().jackson2ObjectMapperBuilder().build();
    }
}
