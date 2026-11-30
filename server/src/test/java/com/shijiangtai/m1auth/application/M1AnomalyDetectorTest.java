package com.shijiangtai.m1auth.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.shijiangtai.m1auth.application.port.MailSender;
import com.shijiangtai.m1auth.domain.Account;
import com.shijiangtai.m1auth.domain.AccountRepository;
import com.shijiangtai.m1auth.domain.EmailAddress;
import com.shijiangtai.m1auth.domain.M1OpsRepository;
import com.shijiangtai.m1auth.domain.M1OpsRepository.FailureCluster;
import com.shijiangtai.m1auth.domain.M1OpsRepository.MultiIpCluster;
import com.shijiangtai.m1auth.domain.M1OpsRepository.SecurityAlert;
import com.shijiangtai.shared.domain.AccountId;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class M1AnomalyDetectorTest {

    private static final Instant NOW = Instant.parse("2026-11-30T10:35:00Z");
    private static final Instant WINDOW_START = Instant.parse("2026-11-30T10:30:00Z");
    private static final UUID ACCOUNT_ID = UUID.fromString("00000000-0000-0000-0000-0000000000aa");
    private static final UUID ALERT_ID = UUID.fromString("00000000-0000-0000-0000-0000000000bb");

    @Test
    void repeatedFailureWritesAlertAndNotifiesVerifiedEmail() {
        M1OpsRepository repository = mock(M1OpsRepository.class);
        when(repository.findFailureClusters(any(), eq(3), eq(200)))
                .thenReturn(List.of(new FailureCluster(ACCOUNT_ID, "1.2.3.4", 5)));
        when(repository.saveAlert(any())).thenReturn(Optional.of(ALERT_ID));
        MailSender mail = mock(MailSender.class);
        M1AnomalyDetector detector = new M1AnomalyDetector(
                repository, accountsWithVerifiedEmail(), mail);

        var run = detector.detect(NOW, 3, 9, 10, 200);

        assertThat(run.alerts()).isEqualTo(1);
        assertThat(run.notified()).isEqualTo(1);

        ArgumentCaptor<SecurityAlert> alert = ArgumentCaptor.forClass(SecurityAlert.class);
        verify(repository).saveAlert(alert.capture());
        assertThat(alert.getValue().alertType()).isEqualTo("repeated_failure");
        assertThat(alert.getValue().ip()).isEqualTo("1.2.3.4");
        assertThat(alert.getValue().windowStart()).isEqualTo(WINDOW_START);
        assertThat(alert.getValue().detail()).contains("5 次").doesNotContain("Passw0rd");

        verify(mail).send(eq("student@example.com"), contains("重复登录失败"), contains("5 次"));
        verify(repository).markAlertNotified(ALERT_ID);
    }

    @Test
    void scansSlidingWindowInsteadOfOnlyCurrentAlignedBucket() {
        M1OpsRepository repository = mock(M1OpsRepository.class);
        when(repository.findFailureClusters(any(), eq(3), eq(200))).thenReturn(List.of());
        when(repository.findMultiIpSuccessClusters(any(), eq(3), eq(200))).thenReturn(List.of());

        new M1AnomalyDetector(repository, mock(AccountRepository.class), mock(MailSender.class))
                .detect(NOW, 3, 3, 10, 200);

        // NOW=10:35，对齐桶为 10:30；若只扫桶内，10:25–10:30 的事件会永久漏检
        Instant expectedFrom = Instant.parse("2026-11-30T10:25:00Z");
        verify(repository).findFailureClusters(eq(expectedFrom), eq(3), eq(200));
        verify(repository).findMultiIpSuccessClusters(eq(expectedFrom), eq(3), eq(200));
    }

    @Test
    void duplicateWindowIsSkippedWithoutSendingAgain() {
        M1OpsRepository repository = mock(M1OpsRepository.class);
        when(repository.findFailureClusters(any(), eq(3), eq(200))).thenReturn(List.of());
        when(repository.findMultiIpSuccessClusters(any(), eq(2), eq(200)))
                .thenReturn(List.of(new MultiIpCluster(ACCOUNT_ID, 4)));
        when(repository.saveAlert(any())).thenReturn(Optional.empty());
        MailSender mail = mock(MailSender.class);

        var run = new M1AnomalyDetector(repository, accountsWithVerifiedEmail(), mail)
                .detect(NOW, 3, 2, 10, 200);

        assertThat(run.alerts()).isZero();
        assertThat(run.notified()).isZero();
        verifyNoInteractions(mail);
    }

    @Test
    void unboundEmailOnlyRecordsAlert() {
        M1OpsRepository repository = mock(M1OpsRepository.class);
        when(repository.findFailureClusters(any(), eq(3), eq(200)))
                .thenReturn(List.of(new FailureCluster(ACCOUNT_ID, "1.2.3.4", 8)));
        when(repository.saveAlert(any())).thenReturn(Optional.of(ALERT_ID));
        AccountRepository accounts = mock(AccountRepository.class);
        when(accounts.findById(new AccountId(ACCOUNT_ID))).thenReturn(Optional.empty());
        MailSender mail = mock(MailSender.class);

        var run = new M1AnomalyDetector(repository, accounts, mail)
                .detect(NOW, 3, 9, 10, 200);

        assertThat(run.alerts()).isEqualTo(1);
        assertThat(run.notified()).isZero();
        verifyNoInteractions(mail);
    }

    @Test
    void mailFailureDoesNotBreakDetection() {
        M1OpsRepository repository = mock(M1OpsRepository.class);
        when(repository.findFailureClusters(any(), eq(3), eq(200)))
                .thenReturn(List.of(new FailureCluster(ACCOUNT_ID, "1.2.3.4", 8)));
        when(repository.saveAlert(any())).thenReturn(Optional.of(ALERT_ID));
        MailSender mail = mock(MailSender.class);
        doThrow(new MailSender.MailSendException("smtp down"))
                .when(mail).send(any(), any(), any());

        var run = new M1AnomalyDetector(repository, accountsWithVerifiedEmail(), mail)
                .detect(NOW, 3, 9, 10, 200);

        assertThat(run.alerts()).isEqualTo(1);
        assertThat(run.notified()).isZero();
        verify(repository, org.mockito.Mockito.never()).markAlertNotified(any());
    }

    @Test
    void rejectsNonPositiveConfiguration() {
        M1AnomalyDetector detector = new M1AnomalyDetector(
                mock(M1OpsRepository.class), mock(AccountRepository.class), mock(MailSender.class));

        assertThatThrownBy(() -> detector.detect(NOW, 0, 3, 10, 200))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> detector.detect(NOW, 3, 0, 10, 200))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> detector.detect(NOW, 3, 3, 0, 200))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private AccountRepository accountsWithVerifiedEmail() {
        Account account = mock(Account.class);
        when(account.canLoginByEmail()).thenReturn(true);
        when(account.email()).thenReturn(new EmailAddress("student@example.com"));
        AccountRepository accounts = mock(AccountRepository.class);
        when(accounts.findById(new AccountId(ACCOUNT_ID))).thenReturn(Optional.of(account));
        return accounts;
    }
}
