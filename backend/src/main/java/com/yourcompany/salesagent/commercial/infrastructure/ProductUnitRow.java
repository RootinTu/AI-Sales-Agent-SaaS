package com.yourcompany.salesagent.commercial.infrastructure;

import java.time.Instant;
import java.util.UUID;

public class ProductUnitRow {
    private UUID id;
    private UUID organizationId;
    private String code;
    private String name;
    private String symbol;
    private int sortOrder;
    private boolean isDefault;
    private boolean active;
    private Instant updatedAt;

    public UUID getId() { return id; }
    public void setId(UUID value) { id = value; }
    public UUID getOrganizationId() { return organizationId; }
    public void setOrganizationId(UUID value) { organizationId = value; }
    public String getCode() { return code; }
    public void setCode(String value) { code = value; }
    public String getName() { return name; }
    public void setName(String value) { name = value; }
    public String getSymbol() { return symbol; }
    public void setSymbol(String value) { symbol = value; }
    public int getSortOrder() { return sortOrder; }
    public void setSortOrder(int value) { sortOrder = value; }
    public boolean getIsDefault() { return isDefault; }
    public void setIsDefault(boolean value) { isDefault = value; }
    public boolean isActive() { return active; }
    public void setActive(boolean value) { active = value; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant value) { updatedAt = value; }
}
