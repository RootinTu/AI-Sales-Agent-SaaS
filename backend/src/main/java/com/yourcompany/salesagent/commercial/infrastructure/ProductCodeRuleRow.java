package com.yourcompany.salesagent.commercial.infrastructure;

import java.time.Instant;
import java.util.UUID;

public class ProductCodeRuleRow {
    private UUID organizationId;
    private boolean enabled;
    private String prefix;
    private String dateFormat;
    private String separator;
    private int sequenceLength;
    private long nextSequence;
    private boolean allowManualOverride;
    private Instant updatedAt;

    public UUID getOrganizationId() { return organizationId; }
    public void setOrganizationId(UUID value) { organizationId = value; }
    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean value) { enabled = value; }
    public String getPrefix() { return prefix; }
    public void setPrefix(String value) { prefix = value; }
    public String getDateFormat() { return dateFormat; }
    public void setDateFormat(String value) { dateFormat = value; }
    public String getSeparator() { return separator; }
    public void setSeparator(String value) { separator = value; }
    public int getSequenceLength() { return sequenceLength; }
    public void setSequenceLength(int value) { sequenceLength = value; }
    public long getNextSequence() { return nextSequence; }
    public void setNextSequence(long value) { nextSequence = value; }
    public boolean isAllowManualOverride() { return allowManualOverride; }
    public void setAllowManualOverride(boolean value) { allowManualOverride = value; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant value) { updatedAt = value; }
}
