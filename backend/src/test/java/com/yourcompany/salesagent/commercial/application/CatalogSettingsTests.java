package com.yourcompany.salesagent.commercial.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.type.JdbcType;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.yourcompany.salesagent.auth.security.AuthPrincipal;
import com.yourcompany.salesagent.commercial.api.CatalogRequests;
import com.yourcompany.salesagent.commercial.infrastructure.CommercialMapper;
import com.yourcompany.salesagent.commercial.infrastructure.ProductCodeRuleRow;
import com.yourcompany.salesagent.commercial.infrastructure.ProductRow;
import com.yourcompany.salesagent.commercial.infrastructure.ProductUnitRow;
import com.yourcompany.salesagent.shared.persistence.UuidTypeHandler;

class CatalogSettingsTests {
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-12T07:00:00Z"), ZoneOffset.UTC);
    private static final UUID ORG = UUID.randomUUID();
    private static final UUID MEMBER = UUID.randomUUID();

    private static AuthPrincipal actor(String role) {
        return new AuthPrincipal(null, UUID.randomUUID(), ORG, MEMBER, "mgr@test.local", "Manager", "Team", role, CLOCK.instant().plusSeconds(900));
    }

    @Test
    void parsesCommercialMapperXml() throws Exception {
        var configuration = new MybatisConfiguration();
        configuration.getTypeHandlerRegistry().register(UUID.class, JdbcType.OTHER, UuidTypeHandler.class);
        configuration.getTypeHandlerRegistry().register(UUID.class, UuidTypeHandler.class);
        configuration.addMapper(CommercialMapper.class);
        try (var input = getClass().getResourceAsStream("/mapper/commercial/CommercialMapper.xml")) {
            assertThat(input).isNotNull();
            assertThatCode(() -> new XMLMapperBuilder(
                    input,
                    configuration,
                    "mapper/commercial/CommercialMapper.xml",
                    configuration.getSqlFragments()).parse())
                    .doesNotThrowAnyException();
        }
    }

    @Test
    void formatsProductCodesAccordingToRule() {
        assertThat(CatalogService.formatProductCode("prd", "YYYYMM", "-", 4, 7, CLOCK.instant()))
                .isEqualTo("PRD-202612-0007");
        assertThat(CatalogService.formatProductCode("SKU", "NONE", "_", 3, 12, CLOCK.instant()))
                .isEqualTo("SKU_012");
        assertThat(CatalogService.formatProductCode("INV", "YYYYMMDD", "", 5, 1, CLOCK.instant()))
                .isEqualTo("INV2026121200001");
    }

    @Test
    void autoGeneratesSkuSkippingExistingCollisionsAndBlocksManualOverrideWhenLocked() {
        var mapper = mock(CommercialMapper.class);
        var service = new CatalogService(mapper, CLOCK);

        var rule = new ProductCodeRuleRow();
        rule.setOrganizationId(ORG);
        rule.setEnabled(true);
        rule.setPrefix("PRD");
        rule.setDateFormat("YYYYMM");
        rule.setSeparator("-");
        rule.setSequenceLength(4);
        rule.setNextSequence(1L);
        rule.setAllowManualOverride(false);

        when(mapper.findCodeRule(ORG)).thenReturn(rule);
        when(mapper.lockCodeRule(ORG)).thenReturn(rule);
        when(mapper.productSkuExists(ORG, "PRD-202612-0001")).thenReturn(1);
        when(mapper.productSkuExists(ORG, "PRD-202612-0002")).thenReturn(0);
        when(mapper.product(eq(ORG), any())).thenAnswer(inv -> {
            var row = new ProductRow();
            row.setId(inv.getArgument(1));
            row.setSku("PRD-202612-0002");
            return row;
        });

        assertThatThrownBy(() -> service.saveProduct(actor("OWNER"), null,
                new CatalogRequests.Product("CUSTOM-1", "逆变器", "台", new BigDecimal("1999"), new BigDecimal("13"), true, "", null)))
                .isInstanceOf(CommercialException.class)
                .hasMessageContaining("禁用手动修改");

        var saved = service.saveProduct(actor("OWNER"), null,
                new CatalogRequests.Product("", "逆变器", "台", new BigDecimal("1999"), new BigDecimal("13"), true, "", null));

        assertThat(saved.getSku()).isEqualTo("PRD-202612-0002");
        verify(mapper).advanceCodeRuleSequence(ORG, 3L, CLOCK.instant());
        var captor = ArgumentCaptor.forClass(CatalogRequests.Product.class);
        verify(mapper).insertProduct(eq(ORG), any(), captor.capture(), eq(CLOCK.instant()));
        assertThat(captor.getValue().sku()).isEqualTo("PRD-202612-0002");
    }

    @Test
    void rejectsDisabledUnitOnNewProductAndBlocksDeletingInUseUnit() {
        var mapper = mock(CommercialMapper.class);
        var service = new CatalogService(mapper, CLOCK);

        var disabledUnit = new ProductUnitRow();
        disabledUnit.setId(UUID.randomUUID());
        disabledUnit.setOrganizationId(ORG);
        disabledUnit.setCode("BOX");
        disabledUnit.setName("箱");
        disabledUnit.setActive(false);

        when(mapper.findCodeRule(ORG)).thenReturn(null);
        when(mapper.unitByName(ORG, "箱")).thenReturn(disabledUnit);

        assertThatThrownBy(() -> service.saveProduct(actor("OWNER"), null,
                new CatalogRequests.Product("SKU-01", "电池包", "箱", new BigDecimal("500"), new BigDecimal("13"), true, "", null)))
                .isInstanceOf(CommercialException.class)
                .hasMessageContaining("已停用");

        when(mapper.unit(ORG, disabledUnit.getId())).thenReturn(disabledUnit);
        when(mapper.countProductsByUnit(ORG, "箱")).thenReturn(2);
        assertThatThrownBy(() -> service.deleteUnit(actor("OWNER"), disabledUnit.getId()))
                .isInstanceOf(CommercialException.class)
                .hasMessageContaining("已有产品使用");
    }

    @Test
    void preventsDeactivatingLastActiveUnit() {
        var mapper = mock(CommercialMapper.class);
        var service = new CatalogService(mapper, CLOCK);
        var unitId = UUID.randomUUID();
        var activeUnit = new ProductUnitRow();
        activeUnit.setId(unitId);
        activeUnit.setCode("ITEM");
        activeUnit.setName("项");
        activeUnit.setActive(true);
        activeUnit.setIsDefault(true);

        when(mapper.units(ORG)).thenReturn(List.of(activeUnit));
        when(mapper.unit(ORG, unitId)).thenReturn(activeUnit);
        when(mapper.countActiveUnitsExcluding(ORG, unitId)).thenReturn(0);

        assertThatThrownBy(() -> service.saveUnit(actor("ADMIN"), unitId,
                new CatalogRequests.ProductUnit("ITEM", "项", "", 10, false, false)))
                .isInstanceOf(CommercialException.class)
                .hasMessageContaining("至少需要保留一个");
    }
}
