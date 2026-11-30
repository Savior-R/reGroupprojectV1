package com.shijiangtai.m1auth.application;

import com.shijiangtai.m1auth.application.port.MailSender;
import com.shijiangtai.m1auth.domain.Account;
import com.shijiangtai.m1auth.domain.AccountRepository;
import com.shijiangtai.m1auth.domain.M1OpsRepository;
import com.shijiangtai.m1auth.domain.M1OpsRepository.FailureCluster;
import com.shijiangtai.m1auth.domain.M1OpsRepository.MultiIpCluster;
import com.shijiangtai.m1auth.domain.M1OpsRepository.SecurityAlert;
import com.shijiangtai.shared.domain.AccountId;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 异常登录检测（改进建议 §4 方案 B）。
 *
 * <p>扫描一个对齐的时间窗口：① 同账号同 IP 连续失败达阈值（暴力破解特征）；
 * ② 同账号从多个 IP 成功登录。命中后落 {@code security_alerts}，并向已验证邮箱
 * 发送安全提醒；未绑定 / 未验证邮箱的账号只记告警，不发送。
 *
 * <p>窗口起点按 {@code windowMinutes} 对齐，配合告警表的唯一约束，重复扫描同窗口
 * 不会产生重复告警或重复邮件。邮件正文只含时间、类型、IP 与次数，不含任何凭据。
 */
@Service
public class M1AnomalyDetector {

    private static final Logger log = LoggerFactory.getLogger(M1AnomalyDetector.class);

    private final M1OpsRepository repository;
    private final AccountRepository accounts;
    private final MailSender mail;

    public M1AnomalyDetector(
            M1OpsRepository repository, AccountRepository accounts, MailSender mail) {
        this.repository = Objects.requireNonNull(repository, "repository");
        this.accounts = Objects.requireNonNull(accounts, "accounts");
        this.mail = Objects.requireNonNull(mail, "mail");
    }

    /** 执行一次检测，返回本次新建告警数与成功通知数。 */
    public DetectionRun detect(
            Instant now, int failureThreshold, int multiIpThreshold,
            int windowMinutes, int batchSize) {
        Objects.requireNonNull(now, "now");
        if (failureThreshold <= 0 || multiIpThreshold <= 0
                || windowMinutes <= 0 || batchSize <= 0) {
            throw new IllegalArgumentException(
                    "failureThreshold / multiIpThreshold / windowMinutes / batchSize "
                            + "must be positive");
        }

        long windowMillis = Duration.ofMinutes(windowMinutes).toMillis();
        Instant windowStart = Instant.ofEpochMilli(
                (now.toEpochMilli() / windowMillis) * windowMillis);

        int alerts = 0;
        int notified = 0;
        for (FailureCluster cluster : repository.findFailureClusters(
                windowStart, failureThreshold, batchSize)) {
            String detail = "窗口内同一 IP 登录失败 " + cluster.failures() + " 次";
            Optional<UUID> id = repository.saveAlert(new SecurityAlert(
                    cluster.accountId(), "repeated_failure", "password",
                    cluster.ip(), detail, windowStart));
            if (id.isPresent()) {
                alerts++;
                if (notify(cluster.accountId(), "重复登录失败", detail)) {
                    repository.markAlertNotified(id.get());
                    notified++;
                }
            }
        }

        for (MultiIpCluster cluster : repository.findMultiIpSuccessClusters(
                windowStart, multiIpThreshold, batchSize)) {
            String detail = "窗口内从 " + cluster.distinctIps() + " 个不同 IP 登录成功";
            Optional<UUID> id = repository.saveAlert(new SecurityAlert(
                    cluster.accountId(), "multi_ip_success", null,
                    null, detail, windowStart));
            if (id.isPresent()) {
                alerts++;
                if (notify(cluster.accountId(), "异地登录提醒", detail)) {
                    repository.markAlertNotified(id.get());
                    notified++;
                }
            }
        }

        DetectionRun run = new DetectionRun(alerts, notified);
        log.info("M1 anomaly detection: windowStart={}, alerts={}, notified={}",
                windowStart, run.alerts(), run.notified());
        return run;
    }

    /** 未绑定 / 未验证邮箱只记告警；发送失败不影响后续检测。 */
    private boolean notify(UUID accountId, String subject, String detail) {
        Optional<Account> found = accounts.findById(new AccountId(accountId));
        if (found.isEmpty() || !found.get().canLoginByEmail()) {
            return false;
        }
        try {
            mail.send(found.get().email().value(),
                    "账号安全提醒：" + subject,
                    "您的账号在 " + detail + "。如非本人操作，请及时检查账号安全。");
            return true;
        } catch (MailSender.MailSendException exception) {
            log.warn("Security alert email failed: accountId={}", accountId, exception);
            return false;
        }
    }

    public record DetectionRun(int alerts, int notified) {
    }
}
