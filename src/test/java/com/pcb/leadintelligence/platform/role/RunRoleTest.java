package com.pcb.leadintelligence.platform.role;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RunRoleTest {

    @ParameterizedTest
    @CsvSource({
            "api,API",
            "worker,WORKER",
            "collector,COLLECTOR",
            "mock-upstream,MOCK_UPSTREAM",
            "migration,MIGRATION",
            "'  API  ',API",
            "Worker,WORKER"
    })
    void parsesKnownRolesCaseAndWhitespaceInsensitively(String raw, RunRole expected) {
        assertThat(RunRole.from(raw)).isEqualTo(expected);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "scheduler", "api2"})
    void rejectsUnknownRolesWithActionableMessage(String raw) {
        assertThatThrownBy(() -> RunRole.from(raw))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("未知运行角色")
                .hasMessageContaining("api");
    }

    @Test
    void nullIsRejectedRatherThanDefaulted() {
        assertThatThrownBy(() -> RunRole.from(null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void findReturnsEmptyForUnknown() {
        assertThat(RunRole.find("nope")).isEmpty();
        assertThat(RunRole.find("API")).contains(RunRole.API);
        assertThat(RunRole.find(null)).isEmpty();
    }
}
