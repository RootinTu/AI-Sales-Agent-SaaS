package com.yourcompany.salesagent.customer.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.yourcompany.salesagent.auth.security.AuthPrincipal;
import com.yourcompany.salesagent.customer.api.CustomerUpsertRequest;
import com.yourcompany.salesagent.customer.domain.Customer;
import com.yourcompany.salesagent.customer.domain.CustomerContact;
import com.yourcompany.salesagent.customer.domain.CustomerSource;
import com.yourcompany.salesagent.customer.domain.CustomerStage;
import com.yourcompany.salesagent.customer.domain.CustomerStatus;
import com.yourcompany.salesagent.customer.infrastructure.CustomerContactMapper;
import com.yourcompany.salesagent.customer.infrastructure.CustomerMapper;
import com.yourcompany.salesagent.shared.persistence.UuidTypeHandler;

class CustomerServiceTests {

	@BeforeAll
	static void initializeMetadata() {
		var configuration = new MybatisConfiguration();
		configuration.getTypeHandlerRegistry().register(UUID.class, UuidTypeHandler.class);
		var assistant = new MapperBuilderAssistant(configuration, "test");
		TableInfoHelper.initTableInfo(assistant, Customer.class);
		TableInfoHelper.initTableInfo(assistant, CustomerContact.class);
	}

	private final UUID orgId = UUID.randomUUID();
	private final Instant fixedNow = Instant.parse("2026-12-23T08:00:00Z");
	private final Clock fixedClock = Clock.fixed(fixedNow, ZoneOffset.UTC);

	@Test
	void clearsPrimaryContactNameOnManualEditWhilePreservingEmailAndPhone() {
		var customerMapper = mock(CustomerMapper.class);
		var contactMapper = mock(CustomerContactMapper.class);
		var service = new CustomerService(customerMapper, contactMapper, fixedClock);
		var actor = new AuthPrincipal(
				UUID.randomUUID(), UUID.randomUUID(), orgId, UUID.randomUUID(),
				"admin@example.com", "管理员", "测试组织", "ADMIN", fixedNow.plusSeconds(3600));

		var customer = Customer.create(orgId, "BravoTest", fixedNow.minusSeconds(60));
		var existingContact = CustomerContact.primary(
				orgId, customer.getId(), "Li", "b@example.com", "+86-13800138000", fixedNow.minusSeconds(60));

		when(customerMapper.selectOne(any())).thenReturn(customer);
		when(customerMapper.updateById(any(Customer.class))).thenReturn(1);
		when(customerMapper.selectOwners(orgId)).thenReturn(List.of());
		when(contactMapper.selectOne(any())).thenReturn(existingContact);
		when(contactMapper.updateById(any(CustomerContact.class))).thenReturn(1);

		// 手动编辑：清空联系人姓名，仅保留邮箱与电话
		var response = service.updateCustomer(actor, customer.getId(), new CustomerUpsertRequest(
				"BravoTest", null, null, null,
				CustomerStage.LEAD, CustomerStatus.ACTIVE, CustomerSource.MANUAL,
				null, null, null, null, null,
				null, "b@example.com", "+86-13800138000"));

		var contactCaptor = ArgumentCaptor.forClass(CustomerContact.class);
		verify(contactMapper).updateById(contactCaptor.capture());
		assertThat(contactCaptor.getValue().getFullName()).isEmpty();
		assertThat(contactCaptor.getValue().getEmail()).isEqualTo("b@example.com");
		assertThat(contactCaptor.getValue().getPhone()).isEqualTo("+86-13800138000");

		assertThat(response.primaryContact()).isNotNull();
		assertThat(response.primaryContact().name()).isNull();
		assertThat(response.primaryContact().email()).isEqualTo("b@example.com");
		assertThat(response.primaryContact().phone()).isEqualTo("+86-13800138000");
	}

	@Test
	void archivesPrimaryContactWhenNameEmailAndPhoneAreAllCleared() {
		var customerMapper = mock(CustomerMapper.class);
		var contactMapper = mock(CustomerContactMapper.class);
		var service = new CustomerService(customerMapper, contactMapper, fixedClock);
		var actor = new AuthPrincipal(
				UUID.randomUUID(), UUID.randomUUID(), orgId, UUID.randomUUID(),
				"admin@example.com", "管理员", "测试组织", "ADMIN", fixedNow.plusSeconds(3600));

		var customer = Customer.create(orgId, "BravoTest", fixedNow.minusSeconds(60));
		var existingContact = CustomerContact.primary(
				orgId, customer.getId(), "Li", "b@example.com", "+86-13800138000", fixedNow.minusSeconds(60));

		when(customerMapper.selectOne(any())).thenReturn(customer);
		when(customerMapper.updateById(any(Customer.class))).thenReturn(1);
		when(customerMapper.selectOwners(orgId)).thenReturn(List.of());
		when(contactMapper.selectOne(any())).thenReturn(existingContact);
		when(contactMapper.updateById(any(CustomerContact.class))).thenReturn(1);

		var response = service.updateCustomer(actor, customer.getId(), new CustomerUpsertRequest(
				"BravoTest", null, null, null,
				CustomerStage.LEAD, CustomerStatus.ACTIVE, CustomerSource.MANUAL,
				null, null, null, null, null,
				null, null, null));

		var contactCaptor = ArgumentCaptor.forClass(CustomerContact.class);
		verify(contactMapper).updateById(contactCaptor.capture());
		assertThat(contactCaptor.getValue().getDeletedAt()).isEqualTo(fixedNow);
		assertThat(response.primaryContact()).isNull();
	}
}
