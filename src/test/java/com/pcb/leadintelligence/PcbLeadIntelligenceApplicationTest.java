package com.pcb.leadintelligence;

import com.pcb.fixture.MockUpstreamApplication;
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
    void onlyHttpServingRolesStartAServletContainer() {
        assertThat(PcbLeadIntelligenceApplication.webApplicationTypeFor(RunRole.API))
                .isEqualTo(WebApplicationType.SERVLET);
        assertThat(PcbLeadIntelligenceApplication.webApplicationTypeFor(RunRole.MOCK_UPSTREAM))
                .isEqualTo(WebApplicationType.SERVLET);
        assertThat(PcbLeadIntelligenceApplication.webApplicationTypeFor(RunRole.WORKER))
                .isEqualTo(WebApplicationType.NONE);
        assertThat(PcbLeadIntelligenceApplication.webApplicationTypeFor(RunRole.COLLECTOR))
                .isEqualTo(WebApplicationType.NONE);
        assertThat(PcbLeadIntelligenceApplication.webApplicationTypeFor(RunRole.MIGRATION))
                .isEqualTo(WebApplicationType.NONE);
    }

    @Test
    void mockUpstreamRoleUsesTheNarrowedApplicationSource() {
        assertThat(PcbLeadIntelligenceApplication.applicationSourceFor(RunRole.MOCK_UPSTREAM))
                .isEqualTo(MockUpstreamApplication.class);
        assertThat(PcbLeadIntelligenceApplication.applicationSourceFor(RunRole.API))
                .isEqualTo(PcbLeadIntelligenceApplication.class);
        assertThat(PcbLeadIntelligenceApplication.applicationSourceFor(RunRole.WORKER))
                .isEqualTo(PcbLeadIntelligenceApplication.class);
    }

    /** 夹具启动源若落在业务扫描根内，会被 API 进程当成普通 @Configuration 扫到并关掉数据源。 */
    @Test
    void fixtureApplicationSourceStaysOutsideTheBusinessScanRoot() {
        assertThat(MockUpstreamApplication.class.getPackageName())
                .doesNotStartWith(PcbLeadIntelligenceApplication.class.getPackageName());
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
