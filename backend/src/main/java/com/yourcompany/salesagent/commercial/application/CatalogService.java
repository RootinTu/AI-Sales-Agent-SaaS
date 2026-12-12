package com.yourcompany.salesagent.commercial.application;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yourcompany.salesagent.auth.security.AuthPrincipal;
import com.yourcompany.salesagent.commercial.api.*;
import com.yourcompany.salesagent.commercial.infrastructure.*;

@Service
public class CatalogService {
    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Shanghai");
    private static final Pattern SKU_PATTERN = Pattern.compile("[A-Za-z0-9._-]{1,40}");
    private static final DateTimeFormatter FMT_YEAR = DateTimeFormatter.ofPattern("yyyy");
    private static final DateTimeFormatter FMT_YEAR_MONTH = DateTimeFormatter.ofPattern("yyyyMM");
    private static final DateTimeFormatter FMT_YEAR_MONTH_DAY = DateTimeFormatter.ofPattern("yyyyMMdd");

    private final CommercialMapper mapper;
    private final Clock clock;

    public CatalogService(CommercialMapper mapper, Clock clock) {
        this.mapper = mapper;
        this.clock = clock;
    }

    public IPage<ProductRow> products(AuthPrincipal actor, String query, Boolean active, int page, int size) {
        return mapper.products(Page.of(page + 1L, size), actor.organizationId(), query.strip(), active);
    }

    public ProductRow product(AuthPrincipal actor, UUID id) {
        var row = mapper.product(actor.organizationId(), id);
        if (row == null) throw CommercialAccess.missing("产品不存在");
        return row;
    }

    @Transactional
    public CommercialResponses.CatalogSettings catalogSettings(AuthPrincipal actor) {
        var org = actor.organizationId();
        var rule = loadRuleOrDefault(org);
        var units = ensureUnits(org);
        return new CommercialResponses.CatalogSettings(toRuleView(rule, clock.instant()), units);
    }

    @Transactional
    public CommercialResponses.ProductCodeRuleView saveCodeRule(AuthPrincipal actor, CatalogRequests.ProductCodeRule input) {
        CommercialAccess.manager(actor);
        var normalized = new CatalogRequests.ProductCodeRule(
                input.enabled(),
                input.prefix().strip().toUpperCase(Locale.ROOT),
                input.dateFormat().strip().toUpperCase(Locale.ROOT),
                input.separator(),
                input.sequenceLength(),
                input.nextSequence(),
                input.allowManualOverride());
        var sample = formatProductCode(
                normalized.prefix(),
                normalized.dateFormat(),
                normalized.separator(),
                normalized.sequenceLength(),
                normalized.nextSequence(),
                clock.instant());
        if (sample.length() > 40) {
            throw new CommercialException("编码规则生成的示例超过 40 位上限，请缩短前缀或流水号位数");
        }
        var now = clock.instant();
        mapper.upsertCodeRule(actor.organizationId(), normalized, now);
        return toRuleView(loadRuleOrDefault(actor.organizationId()), now);
    }

    @Transactional
    public ProductUnitRow saveUnit(AuthPrincipal actor, UUID id, CatalogRequests.ProductUnit input) {
        CommercialAccess.manager(actor);
        var org = actor.organizationId();
        var now = clock.instant();
        ensureUnits(org);

        var name = input.name().strip();
        if (name.isEmpty()) throw new CommercialException("计量单位名称不能为空");
        var code = input.code().strip().toUpperCase(Locale.ROOT);
        var symbol = input.symbol().strip();

        ProductUnitRow existing = null;
        if (id != null) {
            existing = mapper.unit(org, id);
            if (existing == null) throw CommercialAccess.missing("计量单位不存在");
        }
        boolean active = input.active();
        boolean isDefault = active && input.isDefault();
        if (!active && mapper.countActiveUnitsExcluding(org, id) == 0) {
            throw new CommercialException("至少需要保留一个已启用的计量单位");
        }
        var normalized = new CatalogRequests.ProductUnit(code, name, symbol, input.sortOrder(), isDefault, active);
        if (isDefault) {
            mapper.clearDefaultUnits(org, now);
        }
        var target = id == null ? UUID.randomUUID() : id;
        try {
            if (id == null) {
                mapper.insertUnit(org, target, normalized, now);
            } else {
                mapper.updateUnit(org, target, normalized, now);
            }
        } catch (DataIntegrityViolationException error) {
            throw new CommercialException("计量单位编码或名称已存在");
        }
        ensureOneDefaultUnit(org, now);
        return mapper.unit(org, target);
    }

    @Transactional
    public void deleteUnit(AuthPrincipal actor, UUID id) {
        CommercialAccess.manager(actor);
        var org = actor.organizationId();
        var row = mapper.unit(org, id);
        if (row == null) throw CommercialAccess.missing("计量单位不存在");
        if (mapper.countProductsByUnit(org, row.getName()) > 0) {
            throw new CommercialException("已有产品使用该计量单位，请改为「停用」以保留历史数据");
        }
        if (row.isActive() && mapper.countActiveUnitsExcluding(org, id) == 0) {
            throw new CommercialException("至少需要保留一个已启用的计量单位");
        }
        mapper.deleteUnit(org, id);
        if (row.getIsDefault()) {
            ensureOneDefaultUnit(org, clock.instant());
        }
    }

    @Transactional
    public ProductRow saveProduct(AuthPrincipal actor, UUID id, CatalogRequests.Product input) {
        CommercialAccess.manager(actor);
        var org = actor.organizationId();
        var now = clock.instant();
        ProductRow existing = null;
        if (id != null) {
            existing = product(actor, id);
            if (input.version() == null) throw new CommercialException("请携带产品版本");
        }

        String rawSku = input.sku() == null ? "" : input.sku().strip();
        String resolvedSku;
        if (id == null) {
            var rule = loadRuleOrDefault(org);
            if (rule.isEnabled() && !rule.isAllowManualOverride()) {
                if (!rawSku.isEmpty()) {
                    throw new CommercialException("当前编码规则已禁用手动修改，请留空由系统自动生成");
                }
                resolvedSku = generateNextSkuLocked(org, now);
            } else if (rawSku.isEmpty()) {
                if (!rule.isEnabled()) {
                    throw new CommercialException("请输入产品编码，或先在「编码规则与单位」中启用自动编码");
                }
                resolvedSku = generateNextSkuLocked(org, now);
            } else {
                resolvedSku = validateManualSku(rawSku);
            }
        } else {
            if (rawSku.isEmpty()) throw new CommercialException("请输入产品编码");
            resolvedSku = validateManualSku(rawSku);
        }

        String unitName = input.unit().strip();
        if (unitName.isEmpty()) throw new CommercialException("请选择计量单位");
        var unitRow = mapper.unitByName(org, unitName);
        if (unitRow != null && !unitRow.isActive()) {
            boolean unchangedHistoricalUnit = existing != null && unitName.equals(existing.getUnit());
            if (!unchangedHistoricalUnit) {
                throw new CommercialException("计量单位「" + unitName + "」已停用，请选择已启用的计量单位");
            }
        }

        var normalizedInput = new CatalogRequests.Product(
                resolvedSku,
                input.name().strip(),
                unitName,
                input.listPrice(),
                input.taxRate(),
                input.active(),
                input.description(),
                input.version());
        var target = id == null ? UUID.randomUUID() : id;
        try {
            if (id == null) mapper.insertProduct(org, target, normalizedInput, now);
            else CommercialAccess.changed(mapper.updateProduct(org, target, normalizedInput, now));
        } catch (DataIntegrityViolationException error) {
            throw new CommercialException("产品编码已存在或格式不正确");
        }
        return product(actor, target);
    }

    public List<PriceBookRow> books(AuthPrincipal actor) { return mapper.books(actor.organizationId()); }

    public CommercialResponses.PriceBookDetail book(AuthPrincipal actor, UUID id) {
        var row = mapper.book(actor.organizationId(), id);
        if (row == null) throw CommercialAccess.missing("价格表不存在");
        return new CommercialResponses.PriceBookDetail(row, mapper.entries(actor.organizationId(), id));
    }

    @Transactional
    public CommercialResponses.PriceBookDetail saveBook(AuthPrincipal actor, UUID id, CatalogRequests.PriceBook input) {
        CommercialAccess.manager(actor);
        if (input.validUntil().isBefore(input.validFrom())) throw new CommercialException("价格表结束日期不能早于开始日期");
        var ids = new HashSet<UUID>();
        for (var entry : input.entries()) {
            if (!ids.add(entry.productId())) throw new CommercialException("价格表中不能重复添加同一产品");
            product(actor, entry.productId());
        }
        var target = id == null ? UUID.randomUUID() : id;
        if (id == null) mapper.insertBook(actor.organizationId(), target, input, clock.instant());
        else {
            var row = mapper.lockBook(actor.organizationId(), id);
            if (row == null) throw CommercialAccess.missing("价格表不存在");
            CommercialAccess.version(row.getVersion(), input.version());
            CommercialAccess.changed(mapper.updateBook(actor.organizationId(), id, input, clock.instant()));
            mapper.deleteEntries(actor.organizationId(), id);
        }
        for (var entry : input.entries()) mapper.insertEntry(actor.organizationId(), target, entry);
        return book(actor, target);
    }

    static String formatProductCode(String prefix, String dateFormat, String separator, int sequenceLength, long sequence, Instant now) {
        var parts = new ArrayList<String>(3);
        if (prefix != null && !prefix.isBlank()) {
            parts.add(prefix.strip().toUpperCase(Locale.ROOT));
        }
        String datePart = formatDatePart(dateFormat, now);
        if (!datePart.isEmpty()) {
            parts.add(datePart);
        }
        parts.add(String.format(Locale.ROOT, "%0" + sequenceLength + "d", sequence));
        return String.join(separator == null ? "" : separator, parts);
    }

    private static String formatDatePart(String dateFormat, Instant now) {
        if (dateFormat == null || dateFormat.isBlank() || "NONE".equalsIgnoreCase(dateFormat)) return "";
        LocalDate date = LocalDate.ofInstant(now, BUSINESS_ZONE);
        return switch (dateFormat.toUpperCase(Locale.ROOT)) {
            case "YYYY" -> FMT_YEAR.format(date);
            case "YYYYMM" -> FMT_YEAR_MONTH.format(date);
            case "YYYYMMDD" -> FMT_YEAR_MONTH_DAY.format(date);
            default -> "";
        };
    }

    private static String validateManualSku(String rawSku) {
        String upper = rawSku.toUpperCase(Locale.ROOT);
        if (!SKU_PATTERN.matcher(upper).matches()) {
            throw new CommercialException("产品编码仅支持字母、数字、点、下划线或连字符，且不超过 40 位");
        }
        return upper;
    }

    private ProductCodeRuleRow loadRuleOrDefault(UUID org) {
        var row = mapper.findCodeRule(org);
        if (row != null) return row;
        var def = new ProductCodeRuleRow();
        def.setOrganizationId(org);
        def.setEnabled(false);
        def.setPrefix("PRD");
        def.setDateFormat("NONE");
        def.setSeparator("-");
        def.setSequenceLength(4);
        def.setNextSequence(1L);
        def.setAllowManualOverride(true);
        return def;
    }

    private String generateNextSkuLocked(UUID org, Instant now) {
        mapper.initCodeRuleIfAbsent(org, now);
        var locked = mapper.lockCodeRule(org);
        if (locked == null) locked = loadRuleOrDefault(org);
        long seq = Math.max(1L, locked.getNextSequence());
        for (int attempt = 0; attempt < 200; attempt++) {
            String candidate = formatProductCode(
                    locked.getPrefix(),
                    locked.getDateFormat(),
                    locked.getSeparator(),
                    locked.getSequenceLength(),
                    seq,
                    now);
            if (candidate.length() > 40) {
                throw new CommercialException("自动生成的产品编码超过 40 位上限，请调整编码规则");
            }
            if (mapper.productSkuExists(org, candidate) == 0) {
                mapper.advanceCodeRuleSequence(org, seq + 1L, now);
                return candidate;
            }
            seq++;
        }
        throw new CommercialException("自动编码流水号冲突过多，请在编码规则中调大下一流水号");
    }

    private List<ProductUnitRow> ensureUnits(UUID org) {
        var list = mapper.units(org);
        if (list != null && !list.isEmpty()) return list;
        mapper.seedDefaultUnits(org, clock.instant());
        return mapper.units(org);
    }

    private void ensureOneDefaultUnit(UUID org, Instant now) {
        var list = mapper.units(org);
        if (list == null || list.isEmpty()) return;
        boolean hasDefault = list.stream().anyMatch(u -> u.isActive() && u.getIsDefault());
        if (!hasDefault) {
            list.stream().filter(ProductUnitRow::isActive).findFirst()
                    .ifPresent(first -> mapper.setUnitDefault(org, first.getId(), now));
        }
    }

    private static CommercialResponses.ProductCodeRuleView toRuleView(ProductCodeRuleRow row, Instant now) {
        String preview = formatProductCode(
                row.getPrefix(),
                row.getDateFormat(),
                row.getSeparator(),
                row.getSequenceLength(),
                row.getNextSequence(),
                now);
        return new CommercialResponses.ProductCodeRuleView(
                row.isEnabled(),
                row.getPrefix(),
                row.getDateFormat(),
                row.getSeparator(),
                row.getSequenceLength(),
                row.getNextSequence(),
                row.isAllowManualOverride(),
                preview,
                row.getUpdatedAt());
    }
}
