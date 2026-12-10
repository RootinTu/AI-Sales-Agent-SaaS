package com.yourcompany.salesagent.mail.application;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import com.yourcompany.salesagent.auth.security.AuthPrincipal;
import com.yourcompany.salesagent.mail.infrastructure.*;
import com.yourcompany.salesagent.mail.api.*;
import com.yourcompany.salesagent.agent.infrastructure.AgentWorkflowMapper;
import com.yourcompany.salesagent.file.application.FileStorageService;
import com.yourcompany.salesagent.interaction.application.ChatAnalysisService;
import com.yourcompany.salesagent.tool.email.EmailConfigurationService;

class MailConversationTests {
    private final UUID org=UUID.randomUUID(), member=UUID.randomUUID(), id=UUID.randomUUID();
    private final MailMapper mapper=mock(MailMapper.class);
    private final AgentWorkflowMapper agent=mock(AgentWorkflowMapper.class);
    private final ChatAnalysisService analysis=mock(ChatAnalysisService.class);
    private final MailConversationService service=new MailConversationService(mapper,mock(MailSyncService.class),agent,mock(FileStorageService.class),mock(EmailConfigurationService.class),analysis,Clock.systemUTC());
    private AuthPrincipal actor(String role) { return new AuthPrincipal(null,UUID.randomUUID(),org,member,"sales@test.local","Sales","Team",role,Instant.now().plusSeconds(900)); }
    @Test void salesCannotReadUnmatchedMailboxContents() {
        var row=new MailMessageRow(); when(mapper.message(org,id)).thenReturn(row);
        assertThatThrownBy(() -> service.get(actor("SALES"),id)).isInstanceOf(AccessDeniedException.class);
    }
    @Test void readOnlyUsersCannotCreateReplyApprovalsOrInvokeModels() {
        assertThatThrownBy(() -> service.reply(actor("VIEWER"),id,new MailReplyRequest("reply","body",List.of(),0))).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> service.analyze(actor("VIEWER"),id)).isInstanceOf(AccessDeniedException.class);
        verifyNoInteractions(agent,analysis);
    }
    @Test void salesCannotReadAnotherOwnersMail() {
        var row=new MailMessageRow(); var customer=new MailCustomerRow(); customer.setId(UUID.randomUUID()); customer.setOwnerMemberId(UUID.randomUUID()); row.setCustomerId(customer.getId());
        when(mapper.message(org,id)).thenReturn(row); when(mapper.customer(org,customer.getId())).thenReturn(customer);
        assertThatThrownBy(() -> service.get(actor("SALES"),id)).isInstanceOf(AccessDeniedException.class);
    }
    @Test void salesCanReadOwnPersonalUnmatchedMail() {
        var row=new MailMessageRow(); row.setId(id); row.setOrganizationId(org); row.setOwnerMemberId(member); row.setStatus("UNMATCHED");
        when(mapper.message(org,id)).thenReturn(row);
        assertThat(service.get(actor("SALES"),id)).isSameAs(row);
    }
    @Test void userCanReadPersonalMailSyncedUnderAnotherTeam() {
        var orgA=UUID.randomUUID(); var salesActor=actor("SALES");
        var row=new MailMessageRow(); row.setId(id); row.setOrganizationId(orgA); row.setOwnerMemberId(UUID.randomUUID()); row.setOwnerUserId(salesActor.userId()); row.setStatus("UNMATCHED");
        when(mapper.message(org,id)).thenReturn(null);
        when(mapper.messageForUser(org,member,id)).thenReturn(row);
        assertThat(service.get(salesActor,id)).isSameAs(row);
    }
    @Test void personalOwnerCanClaimAndLinkUnmatchedMailFromAnotherTeam() {
        var orgA=UUID.randomUUID(); var salesActor=actor("SALES");
        var row=new MailMessageRow(); row.setId(id); row.setOrganizationId(orgA); row.setOwnerMemberId(UUID.randomUUID()); row.setOwnerUserId(salesActor.userId()); row.setStatus("UNMATCHED");
        var customer=new MailCustomerRow(); customer.setId(UUID.randomUUID()); customer.setOwnerMemberId(member);
        var linkedRow=new MailMessageRow(); linkedRow.setId(id); linkedRow.setOrganizationId(org); linkedRow.setCustomerId(customer.getId()); linkedRow.setOwnerMemberId(member); linkedRow.setStatus("RECEIVED");
        when(mapper.message(org,id)).thenReturn(null, linkedRow);
        when(mapper.messageForUser(org,member,id)).thenReturn(row);
        when(mapper.customer(org,customer.getId())).thenReturn(customer);
        when(mapper.claimAndLink(orgA,org,id,customer,null,0L)).thenReturn(1);

        var result=service.link(salesActor,id,new MailLinkRequest(customer.getId(),0L));
        assertThat(result).isSameAs(linkedRow);
        assertThat(row.getOrganizationId()).isEqualTo(org);
        verify(mapper).claimAndLink(orgA,org,id,customer,null,0L);
    }
}
