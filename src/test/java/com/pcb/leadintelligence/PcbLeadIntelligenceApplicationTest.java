package com.pcb.leadintelligence;

import com.pcb.leadintelligence.platform.role.RunRole;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PcbLeadIntelligenceApplicationTest {

    @Test
    void commandLineRoleWins() {
        assertThat(PcbLeadIntelligenceApplication.resolveRole(new String[] {"--app.role=worker"}))
                .isEqualTo(RunRole.WORKER);
        assertThat(PcbLeadIntelligenceApplication.resolveRole(new String[] {"--app.role=migration"}))
                .isEqualTo(RunRole.MIGRATION);
    }

    @Test
    void defaultsToApiWhenNothingSpecified() {
        assertThat(PcbLeadIntelligenceApplication.resolveRole(new String[0])).isEqualTo(RunRole.API);
    }

    @Test
    void rejectsUnknownRoleInsteadOfFallingBack() {
        assertThatThrownBy(() -> PcbLeadIntelligenceApplication.resolveRole(new String[] {"--app.role=batch"}))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void onlyApiRoleStartsAServletContainer() {
        assertThat(PcbLeadIntelligenceApplication.webApplicationTypeFor(RunRole.API))
                .isEqualTo(WebApplicationType.SERVLET);
        assertThat(PcbLeadIntelligenceApplication.webApplicationTypeFor(RunRole.WORKER))
                .isEqualTo(WebApplicationType.NONE);
        assertThat(PcbLeadIntelligenceApplication.webApplicationTypeFor(RunRole.MIGRATION))
                .isEqualTo(WebApplicationType.NONE);
    }

    @Test
    void nonApiRolesAttachTheirOwnProfile() {
        assertThat(PcbLeadIntelligenceApplication.additionalProfilesFor(RunRole.API)).isEmpty();
        assertThat(PcbLeadIntelligenceApplication.additionalProfilesFor(RunRole.WORKER)).containsExactly("worker");
        assertThat(PcbLeadIntelligenceApplication.additionalProfilesFor(RunRole.MIGRATION))
                .containsExactly("migration");
    }

    @Test
    void onlyMigrationExitsAfterStartup() {
        assertThat(PcbLeadIntelligenceApplication.exitsAfterStartup(RunRole.MIGRATION)).isTrue();
        assertThat(PcbLeadIntelligenceApplication.exitsAfterStartup(RunRole.API)).isFalse();
        assertThat(PcbLeadIntelligenceApplication.exitsAfterStartup(RunRole.WORKER)).isFalse();
    }
}
