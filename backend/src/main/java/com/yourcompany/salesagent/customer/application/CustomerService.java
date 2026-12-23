package com.yourcompany.salesagent.customer.application;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.yourcompany.salesagent.auth.security.AuthPrincipal;
import com.yourcompany.salesagent.auth.security.BusinessAccess;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yourcompany.salesagent.customer.api.CustomerMetricsResponse;
import com.yourcompany.salesagent.customer.api.CustomerResponse;
import com.yourcompany.salesagent.customer.api.CustomerResponse.PrimaryContactResponse;
import com.yourcompany.salesagent.customer.api.CustomerUpsertRequest;
import com.yourcompany.salesagent.customer.api.OwnerOptionResponse;
import com.yourcompany.salesagent.customer.domain.Customer;
import com.yourcompany.salesagent.customer.domain.CustomerContact;
import com.yourcompany.salesagent.customer.domain.CustomerSource;
import com.yourcompany.salesagent.customer.domain.CustomerStage;
import com.yourcompany.salesagent.customer.domain.CustomerStatus;
import com.yourcompany.salesagent.customer.infrastructure.CustomerContactMapper;
import com.yourcompany.salesagent.customer.infrastructure.CustomerMapper;

@Service
public class CustomerService {

	private final CustomerMapper customerMapper;
	private final CustomerContactMapper contactMapper;
	private final Clock clock;

	public CustomerService(
			CustomerMapper customerMapper,
			CustomerContactMapper contactMapper,
			Clock clock) {
		this.customerMapper = customerMapper;
		this.contactMapper = contactMapper;
		this.clock = clock;
	}

	@Transactional(readOnly = true)
	public IPage<CustomerResponse> findCustomers(
			AuthPrincipal actor,
			String keyword,
			CustomerStage stage,
			CustomerStatus status,
			int page,
			int size) {
		var organizationId = BusinessAccess.organizationId(actor);
		var customerPage = customerMapper.selectPage(
				Page.of(page + 1L, size),
				buildQuery(organizationId, keyword, stage, status));
		var contacts = loadPrimaryContacts(organizationId, customerPage.getRecords());
		var owners = loadOwners(organizationId).stream().collect(Collectors.toMap(OwnerOptionResponse::id, OwnerOptionResponse::name));
		var records = customerPage.getRecords().stream()
				.map(customer -> toResponse(customer, contacts.get(customer.getId()), owners))
				.toList();

		return new Page<CustomerResponse>(customerPage.getCurrent(), customerPage.getSize(), customerPage.getTotal())
				.setRecords(records);
	}

	@Transactional(readOnly = true)
	public CustomerResponse findCustomer(AuthPrincipal actor, UUID customerId) {
		var organizationId = BusinessAccess.organizationId(actor);
		var customer = findEntity(organizationId, customerId);
		var contact = contactMapper.selectOne(primaryContactQuery(organizationId, customerId).last("LIMIT 1"));
		var owners = loadOwners(organizationId).stream().collect(Collectors.toMap(OwnerOptionResponse::id, OwnerOptionResponse::name));
		return toResponse(customer, contact, owners);
	}

	@Transactional
	public CustomerResponse createCustomer(AuthPrincipal actor, CustomerUpsertRequest request) {
		BusinessAccess.requireWriter(actor);
		var organizationId = actor.organizationId();
		validateOwner(organizationId, request.ownerMemberId());
		var now = clock.instant();
		var customer = Customer.create(organizationId, request.name().trim(), now);
		apply(customer, request, now);
		customerMapper.insert(customer);
		var contact = updatePrimaryContact(customer, request, now);
		var owners = loadOwners(organizationId).stream().collect(Collectors.toMap(OwnerOptionResponse::id, OwnerOptionResponse::name));
		return toResponse(customer, contact, owners);
	}

	@Transactional
	public CustomerResponse updateCustomer(AuthPrincipal actor, UUID customerId, CustomerUpsertRequest request) {
		return doUpdateCustomer(actor, customerId, null, request);
	}

	@Transactional
	public CustomerResponse updateCustomerWithExpectedVersion(
			AuthPrincipal actor,
			UUID customerId,
			long expectedVersion,
			CustomerUpsertRequest request) {
		return doUpdateCustomer(actor, customerId, expectedVersion, request);
	}

	private CustomerResponse doUpdateCustomer(
			AuthPrincipal actor,
			UUID customerId,
			Long expectedVersion,
			CustomerUpsertRequest request) {
		BusinessAccess.requireWriter(actor);
		var organizationId = actor.organizationId();
		validateOwner(organizationId, request.ownerMemberId());
		var customer = findEntity(organizationId, customerId);
		if (expectedVersion != null && customer.getVersion() != expectedVersion) {
			throw new org.springframework.dao.OptimisticLockingFailureException("客户资料在预览后已被其他成员修改，请重新预检后再更新");
		}
		var now = clock.instant();
		apply(customer, request, now);
		if (customerMapper.updateById(customer) == 0) {
			if (expectedVersion != null) {
				throw new org.springframework.dao.OptimisticLockingFailureException("客户资料已被其他成员并发修改，请重新预检后再更新");
			}
			throw new CustomerValidationException("客户资料已被其他成员更新，请刷新后重试");
		}
		var contact = updatePrimaryContact(customer, request, now);
		var owners = loadOwners(organizationId).stream().collect(Collectors.toMap(OwnerOptionResponse::id, OwnerOptionResponse::name));
		return toResponse(customer, contact, owners);
	}

    @Transactional
    public void deleteCustomer(com.yourcompany.salesagent.auth.security.AuthPrincipal principal, UUID customerId, long version) {
        if (principal == null || !List.of("OWNER", "ADMIN").contains(principal.role())) {
            throw new org.springframework.security.access.AccessDeniedException("仅管理员可删除客户");
        }
        var customer = customerMapper.selectOne(Wrappers.<Customer>lambdaQuery()
                .eq(Customer::getId, customerId)
                .eq(Customer::getOrganizationId, principal.organizationId())
                .isNull(Customer::getDeletedAt).last("FOR UPDATE"));
        if (customer == null) throw new CustomerNotFoundException(customerId);
        if (customer.getVersion() != version) throw new CustomerValidationException("客户资料已更新，请刷新后再删除");
        if (customerMapper.countCustomerQuotes(principal.organizationId(), customerId) > 0) {
            throw new CustomerValidationException("客户已关联报价，不能删除；请保留客户档案以便查询合同与回款");
        }
        var now = clock.instant();
        int changed = customerMapper.update(null, Wrappers.<Customer>lambdaUpdate()
                .eq(Customer::getId, customerId).eq(Customer::getOrganizationId, principal.organizationId())
                .eq(Customer::getVersion, version).isNull(Customer::getDeletedAt)
                .set(Customer::getDeletedAt, now).set(Customer::getUpdatedAt, now)
                .set(Customer::getStatus, CustomerStatus.ARCHIVED).set(Customer::getVersion, version + 1));
        if (changed == 0) throw new CustomerValidationException("客户资料已更新，请刷新后再删除");
    }

	@Transactional(readOnly = true)
	public CustomerMetricsResponse getMetrics(AuthPrincipal actor) {
		return customerMapper.selectMetrics(BusinessAccess.organizationId(actor));
	}

	@Transactional(readOnly = true)
	public List<OwnerOptionResponse> loadOwners(AuthPrincipal actor) {
		return loadOwners(BusinessAccess.organizationId(actor));
	}

	private List<OwnerOptionResponse> loadOwners(UUID organizationId) {
		return customerMapper.selectOwners(organizationId);
	}

	@Transactional(readOnly = true)
	public long countCustomers(
			AuthPrincipal actor,
			String keyword,
			CustomerStage stage,
			CustomerStatus status) {
		var organizationId = BusinessAccess.organizationId(actor);
		Long total = customerMapper.selectCount(buildFilterQuery(organizationId, keyword, stage, status));
		return total == null ? 0L : total;
	}

	@Transactional(readOnly = true)
	public List<CustomerResponse> findCustomersForExportBatch(
			AuthPrincipal actor,
			String keyword,
			CustomerStage stage,
			CustomerStatus status,
			Instant cursorUpdatedAt,
			UUID cursorId,
			int batchSize) {
		var organizationId = BusinessAccess.organizationId(actor);
		int safeSize = Math.max(1, Math.min(2000, batchSize));
		var query = buildFilterQuery(organizationId, keyword, stage, status);
		if (cursorUpdatedAt != null && cursorId != null) {
			query.and(cursor -> cursor
					.lt(Customer::getUpdatedAt, cursorUpdatedAt)
					.or(tie -> tie
							.eq(Customer::getUpdatedAt, cursorUpdatedAt)
							.lt(Customer::getId, cursorId)));
		}
		query.orderByDesc(Customer::getUpdatedAt)
				.orderByDesc(Customer::getId)
				.last("LIMIT " + safeSize);
		var records = customerMapper.selectList(query);
		if (records == null || records.isEmpty()) {
			return List.of();
		}
		var contacts = loadPrimaryContacts(organizationId, records);
		var owners = loadOwners(organizationId).stream()
				.collect(Collectors.toMap(OwnerOptionResponse::id, OwnerOptionResponse::name));
		return records.stream()
				.map(customer -> toResponse(customer, contacts.get(customer.getId()), owners))
				.toList();
	}

	private LambdaQueryWrapper<Customer> buildQuery(
			UUID organizationId,
			String keyword,
			CustomerStage stage,
			CustomerStatus status) {
		return buildFilterQuery(organizationId, keyword, stage, status)
				.orderByDesc(Customer::getUpdatedAt)
				.orderByDesc(Customer::getId);
	}

	private LambdaQueryWrapper<Customer> buildFilterQuery(
			UUID organizationId,
			String keyword,
			CustomerStage stage,
			CustomerStatus status) {
		var query = Wrappers.<Customer>lambdaQuery()
				.eq(Customer::getOrganizationId, organizationId)
				.isNull(Customer::getDeletedAt)
				.eq(stage != null, Customer::getStage, stage)
				.eq(status != null, Customer::getStatus, status);

		if (StringUtils.hasText(keyword)) {
			var normalized = keyword.trim();
			query.and(group -> group
					.like(Customer::getName, normalized)
					.or()
					.like(Customer::getIndustry, normalized)
					.or()
					.like(Customer::getWebsite, normalized));
		}
		return query;
	}

	private Customer findEntity(UUID organizationId, UUID customerId) {
		var customer = customerMapper.selectOne(Wrappers.<Customer>lambdaQuery()
				.eq(Customer::getId, customerId)
				.eq(Customer::getOrganizationId, organizationId)
				.isNull(Customer::getDeletedAt)
				.last("LIMIT 1"));
		if (customer == null) {
			throw new CustomerNotFoundException(customerId);
		}
		return customer;
	}

	private void apply(Customer customer, CustomerUpsertRequest request, Instant now) {
		var attributes = new HashMap<>(customer.getAttributes());
		putOrRemove(attributes, "score", request.score());
		putOrRemove(attributes, "estimatedValue", request.estimatedValue());
		putOrRemove(attributes, "nextAction", trimToNull(request.nextAction()));

		customer.update(
				request.name().trim(),
				trimToNull(request.website()),
				trimToNull(request.industry()),
				trimToNull(request.employeeRange()),
				Objects.requireNonNullElse(request.stage(), CustomerStage.LEAD),
				Objects.requireNonNullElse(request.status(), CustomerStatus.ACTIVE),
				Objects.requireNonNullElse(request.source(), CustomerSource.MANUAL),
				request.ownerMemberId(),
				request.nextFollowUpAt(),
				attributes,
				now);
	}

	private CustomerContact updatePrimaryContact(
			Customer customer,
			CustomerUpsertRequest request,
			Instant now) {
		var organizationId = customer.getOrganizationId();
		var contact = contactMapper.selectOne(primaryContactQuery(organizationId, customer.getId()).last("LIMIT 1"));
		var contactName = trimToNull(request.primaryContactName());
		var contactEmail = trimToNull(request.primaryContactEmail());
		var contactPhone = trimToNull(request.primaryContactPhone());
		if (contactName == null && contactEmail == null && contactPhone == null) {
			if (contact != null) {
				contact.archive(now);
				contactMapper.updateById(contact);
			}
			return null;
		}

		// customer_contact.full_name 为 NOT NULL：
		// - 手动编辑 PUT 语义下，contactName == null 表示显式清空联系人姓名同时保留邮箱/电话，持久化为空串 ""；
		// - 批量导入的“空字段保留原值”语义已由 CustomerImportService.mergeNonEmptyForUpdate 负责合并。
		String persistedName = contactName != null ? contactName : "";

		if (contact == null) {
			contact = CustomerContact.primary(
					organizationId,
					customer.getId(),
					persistedName,
					contactEmail,
					contactPhone,
					now);
			contactMapper.insert(contact);
		}
		else {
			contact.update(
					persistedName,
					contactEmail,
					contactPhone,
					now);
			contactMapper.updateById(contact);
		}
		return contact;
	}

	private LambdaQueryWrapper<CustomerContact> primaryContactQuery(UUID organizationId, UUID customerId) {
		return Wrappers.<CustomerContact>lambdaQuery()
				.eq(CustomerContact::getOrganizationId, organizationId)
				.eq(CustomerContact::getCustomerId, customerId)
				.eq(CustomerContact::isPrimary, true)
				.isNull(CustomerContact::getDeletedAt);
	}

	private Map<UUID, CustomerContact> loadPrimaryContacts(UUID organizationId, Collection<Customer> customers) {
		if (customers.isEmpty()) {
			return Map.of();
		}
		var customerIds = customers.stream().map(Customer::getId).toList();
		return contactMapper.selectList(Wrappers.<CustomerContact>lambdaQuery()
				.eq(CustomerContact::getOrganizationId, organizationId)
				.in(CustomerContact::getCustomerId, customerIds)
				.eq(CustomerContact::isPrimary, true)
				.isNull(CustomerContact::getDeletedAt))
				.stream()
				.collect(Collectors.toMap(CustomerContact::getCustomerId, Function.identity(), (left, right) -> left));
	}

	private CustomerResponse toResponse(
			Customer customer,
			CustomerContact contact,
			Map<UUID, String> owners) {
		var attributes = customer.getAttributes();
		var ownerName = customer.getOwnerMemberId() == null ? null : owners.get(customer.getOwnerMemberId());
		return new CustomerResponse(
				customer.getId(),
				customer.getName(),
				customer.getWebsite(),
				customer.getIndustry(),
				customer.getEmployeeRange(),
				customer.getStage(),
				customer.getStatus(),
				customer.getSource(),
				customer.getOwnerMemberId(),
				ownerName,
				toInteger(attributes.get("score")),
				toBigDecimal(attributes.get("estimatedValue")),
				toStringValue(attributes.get("nextAction")),
				customer.getLastInteractionAt(),
				customer.getNextFollowUpAt(),
				contact == null ? null : new PrimaryContactResponse(trimToNull(contact.getFullName()), contact.getEmail(), contact.getPhone()),
				customer.getCreatedAt(),
				customer.getUpdatedAt(),
				customer.getVersion());
	}

	private void validateOwner(UUID organizationId, UUID ownerMemberId) {
		if (ownerMemberId != null && loadOwners(organizationId).stream().noneMatch(owner -> owner.id().equals(ownerMemberId))) {
			throw new CustomerValidationException("负责人不属于当前组织或账号已停用");
		}
	}

	private static void putOrRemove(Map<String, Object> attributes, String key, Object value) {
		if (value == null) attributes.remove(key);
		else attributes.put(key, value);
	}

	private static String trimToNull(String value) {
		return StringUtils.hasText(value) ? value.trim() : null;
	}

	private static Integer toInteger(Object value) {
		if (value instanceof Number number) return number.intValue();
		if (value instanceof String text && StringUtils.hasText(text)) return Integer.valueOf(text);
		return null;
	}

	private static BigDecimal toBigDecimal(Object value) {
		if (value instanceof BigDecimal decimal) return decimal;
		if (value instanceof Number number) return BigDecimal.valueOf(number.doubleValue());
		if (value instanceof String text && StringUtils.hasText(text)) return new BigDecimal(text);
		return null;
	}

	private static String toStringValue(Object value) {
		return value == null ? null : value.toString();
	}
}
