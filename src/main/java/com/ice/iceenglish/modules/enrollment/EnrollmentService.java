package com.ice.iceenglish.modules.enrollment;

import com.ice.iceenglish.core.mail.Mail;
import com.ice.iceenglish.core.mail.Mailer;
import com.ice.iceenglish.modules.account.AccountAdminService;
import com.ice.iceenglish.modules.account.AccountDtos.IssuedLink;
import com.ice.iceenglish.modules.account.AccountRules;
import com.ice.iceenglish.modules.consultation.LeadNotifier;
import com.ice.iceenglish.modules.enrollment.Enrollment.Status;
import com.ice.iceenglish.modules.enrollment.EnrollmentDtos.Confirmation;
import com.ice.iceenglish.modules.enrollment.EnrollmentDtos.CreateRequest;
import com.ice.iceenglish.modules.enrollment.EnrollmentDtos.Receipt;
import com.ice.iceenglish.modules.enrollment.EnrollmentDtos.Row;
import com.ice.iceenglish.modules.site.EventCounter;
import com.ice.iceenglish.modules.site.SiteSettingsService;
import com.ice.iceenglish.modules.users.entity.User;
import com.ice.iceenglish.modules.users.repository.UserRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class EnrollmentService {

    private static final String CODE_PREFIX = "ICE";
    /** Bỏ các chữ dễ nhầm khi gõ tay: 0/O, 1/I/L. */
    private static final String CODE_LETTERS = "23456789ABCDEFGHJKMNPQRSTUVWXYZ";
    private static final int CODE_LENGTH = 6;
    private static final Pattern CODE = Pattern.compile(CODE_PREFIX + "[" + CODE_LETTERS + "]{" + CODE_LENGTH + "}");
    private static final Duration REUSE_WINDOW = Duration.ofDays(7);
    private static final SecureRandom RANDOM = new SecureRandom();

    private final EnrollmentRepository repository;
    private final UserRepository users;
    private final AccountAdminService accounts;
    private final SiteSettingsService site;
    private final Mailer mailer;
    private final LeadNotifier notifier;
    private final EventCounter events;
    private final Clock serverClock;
    private final int price;
    private final String siteUrl;

    public EnrollmentService(EnrollmentRepository repository, UserRepository users, AccountAdminService accounts,
            SiteSettingsService site, Mailer mailer, LeadNotifier notifier, EventCounter events, Clock serverClock,
            @Value("${app.course.price:699000}") int price,
            @Value("${app.site-url:https://iceenglish.vn}") String siteUrl) {
        this.repository = repository;
        this.users = users;
        this.accounts = accounts;
        this.site = site;
        this.mailer = mailer;
        this.notifier = notifier;
        this.events = events;
        this.serverClock = serverClock;
        this.price = price;
        this.siteUrl = siteUrl;
    }

    @Transactional
    public Receipt create(CreateRequest input, String username) {
        String fullName = AccountRules.fullName(input.fullName());
        String phone = AccountRules.phone(input.phone());
        String email = AccountRules.emailOrNull(input.email());
        User user = username == null ? null : users.findByUsername(username).orElse(null);
        if (user != null && "STUDENT".equals(user.getRole())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Tài khoản này đã là học viên ICE Masterclass rồi.");
        }
        LocalDateTime now = now();
        // Bấm lại hoặc quay lại sau vài ngày vẫn giữ đúng mã chuyển khoản cũ.
        Optional<Enrollment> open = repository
                .findFirstByPhoneAndFullNameIgnoreCaseAndStatusInAndCreatedAtAfterOrderByCreatedAtDesc(
                        phone, fullName, List.of(Status.PENDING, Status.CLAIMED), now.minus(REUSE_WINDOW));
        boolean isNew = open.isEmpty();
        Enrollment enrollment = open.orElseGet(() -> Enrollment.builder().code(newCode()).amount(price)
                .status(Status.PENDING).createdAt(now).build());
        enrollment.setFullName(fullName);
        enrollment.setPhone(phone);
        enrollment.setEmail(email != null ? email : user == null ? enrollment.getEmail() : user.getEmail());
        enrollment.setNote(AccountRules.note(input.note(), 500));
        if (enrollment.getSource() == null) {
            enrollment.setSource(AccountRules.note(input.source(), 40));
        }
        if (user != null) {
            enrollment.setUserId(user.getId());
        }
        Enrollment saved = repository.save(enrollment);
        if (isNew) {
            events.count("enroll_created");
            notifier.message("Có người vừa giữ chỗ ICE Masterclass, mã " + saved.getCode() + ".");
            sendInstructions(saved);
        }
        return receipt(saved);
    }

    @Transactional(readOnly = true)
    public Receipt find(UUID id) {
        return receipt(repository.findById(id).orElseThrow(EnrollmentService::notFound));
    }

    @Transactional
    public Receipt claim(UUID id) {
        Enrollment enrollment = repository.findLocked(id).orElseThrow(EnrollmentService::notFound);
        if (enrollment.getStatus() == Status.PENDING) {
            enrollment.setStatus(Status.CLAIMED);
            enrollment.setClaimedAt(now());
            notifier.message("Đơn " + enrollment.getCode() + " báo đã chuyển khoản. Bạn đối chiếu rồi bấm Đã nhận tiền.");
        }
        return receipt(enrollment);
    }

    /** Người ghi danh lấy đường dẫn đặt mật khẩu ngay trên trang ghi danh, không phải chờ email. */
    @Transactional
    public IssuedLink activation(UUID id) {
        Enrollment enrollment = repository.findById(id).orElseThrow(EnrollmentService::notFound);
        if (enrollment.getStatus() != Status.PAID || enrollment.getUserId() == null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "ICE chưa xác nhận học phí của đơn này.");
        }
        User user = users.findById(enrollment.getUserId()).filter(EnrollmentService::notActivated).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.CONFLICT, "Tài khoản đã kích hoạt rồi, bạn đăng nhập nhé."));
        return accounts.issueActivation(user);
    }

    @Transactional(readOnly = true)
    public List<Row> list() {
        return repository.findTop300ByOrderByCreatedAtDesc().stream().map(Row::from).toList();
    }

    /** Ghi nhận học phí và mở tài khoản học viên. Gọi lại nhiều lần cũng chỉ mở một tài khoản. */
    @Transactional
    public Confirmation confirm(UUID id, String confirmedBy, String paymentRef) {
        Enrollment enrollment = repository.findLocked(id).orElseThrow(EnrollmentService::notFound);
        User user = enrollment.getUserId() == null ? null : users.findByIdForUpdate(enrollment.getUserId()).orElse(null);
        if (enrollment.getStatus() != Status.PAID) {
            if (user == null) {
                String email = enrollment.getEmail() != null && !users.existsByEmail(enrollment.getEmail())
                        ? enrollment.getEmail() : null;
                user = users.save(accounts.newAccount("STUDENT", enrollment.getFullName(), enrollment.getPhone(), email));
                enrollment.setUserId(user.getId());
            } else {
                accounts.makeStudent(user);
                if (user.getPhone() == null) {
                    user.setPhone(enrollment.getPhone());
                }
            }
            enrollment.setStatus(Status.PAID);
            enrollment.setPaidAt(now());
            enrollment.setConfirmedBy(confirmedBy);
            enrollment.setPaymentRef(paymentRef);
            events.count("enroll_paid");
            if (!notActivated(user) && user.getEmail() != null) {
                mailer.send(user.getEmail(), Mail.about("Bạn đã là học viên ICE Masterclass")
                        .title("Chào mừng " + user.getFullName() + " vào lớp!")
                        .paragraph("ICE đã nhận học phí. Tài khoản của bạn vừa được mở toàn bộ đề, từ vựng và bài đọc, "
                                + "đăng nhập như bình thường là thấy.")
                        .button("Vào góc học tập", siteUrl).build(), Mailer.Priority.ESSENTIAL);
            }
        }
        return new Confirmation(Row.from(enrollment), user != null && notActivated(user) ? accounts.issueActivation(user) : null);
    }

    @Transactional
    public Row cancel(UUID id) {
        Enrollment enrollment = repository.findLocked(id).orElseThrow(EnrollmentService::notFound);
        if (enrollment.getStatus() == Status.PAID) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Đơn đã nhận học phí nên không hủy ở đây được.");
        }
        enrollment.setStatus(Status.CANCELLED);
        return Row.from(enrollment);
    }

    /**
     * Ngân hàng báo có tiền vào (qua SePay). Khớp mã và đủ tiền thì tự mở tài khoản; thiếu tiền hoặc không thấy mã
     * thì báo người phụ trách xem lại. Cùng một giao dịch gửi tới nhiều lần chỉ xử lý một lần.
     */
    @Transactional
    public void bankTransfer(String reference, String content, long amount) {
        if (repository.existsByPaymentRef(reference)) {
            return;
        }
        Optional<Enrollment> match = findCode(content).flatMap(repository::findByCode);
        if (match.isEmpty()) {
            return;
        }
        Enrollment enrollment = match.get();
        if (amount >= enrollment.getAmount() && enrollment.getStatus() != Status.PAID) {
            confirm(enrollment.getId(), "Tự động", reference);
            notifier.message("Đã nhận học phí đơn " + enrollment.getCode() + " và mở tài khoản tự động.");
        } else {
            notifier.message("Đơn " + enrollment.getCode() + " có giao dịch " + amount
                    + "đ cần xem lại: " + (enrollment.getStatus() == Status.PAID ? "đơn đã nhận học phí trước đó." : "chưa đủ học phí."));
        }
    }

    /** Ngân hàng hay chèn khoảng trắng, dấu gạch hoặc chữ khác quanh nội dung chuyển khoản. */
    static Optional<String> findCode(String content) {
        String compact = content == null ? "" : content.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
        Matcher matcher = CODE.matcher(compact);
        return matcher.find() ? Optional.of(matcher.group()) : Optional.empty();
    }

    private Receipt receipt(Enrollment e) {
        boolean needsActivation = e.getStatus() == Status.PAID && e.getUserId() != null
                && users.findById(e.getUserId()).filter(EnrollmentService::notActivated).isPresent();
        return new Receipt(e.getId(), e.getCode(), e.getFullName(), e.getAmount(), e.getStatus(), e.getCreatedAt(), needsActivation);
    }

    private void sendInstructions(Enrollment enrollment) {
        if (enrollment.getEmail() == null) {
            return;
        }
        SiteInfoBank bank = SiteInfoBank.from(site);
        Mail.Builder mail = Mail.about("Giữ chỗ ICE Masterclass, mã " + enrollment.getCode())
                .title("Chào " + enrollment.getFullName() + ", chỗ của bạn đã được giữ");
        if (bank == null) {
            mail.paragraph("ICE sẽ gọi vào số bạn để lại để hướng dẫn đóng học phí. Mã ghi danh của bạn là "
                    + enrollment.getCode() + ".");
        } else {
            mail.paragraph("Bạn chuyển khoản học phí theo thông tin dưới đây. Nhớ ghi đúng nội dung để ICE nhận ra bạn.")
                    .list(List.of("Ngân hàng: " + bank.name(), "Số tài khoản: " + bank.number(), "Chủ tài khoản: " + bank.owner(),
                            "Số tiền: " + String.format("%,d", enrollment.getAmount()).replace(',', '.') + "đ",
                            "Nội dung: " + enrollment.getCode()));
        }
        mailer.send(enrollment.getEmail(), mail.button("Xem đơn ghi danh", siteUrl + "/ghi-danh#" + enrollment.getId())
                .small("Nếu bạn chưa đủ 18 tuổi, hãy cho ba mẹ xem trước khi chuyển khoản.").build(), Mailer.Priority.ESSENTIAL);
    }

    private record SiteInfoBank(String name, String number, String owner) {
        static SiteInfoBank from(SiteSettingsService site) {
            var bank = site.current().info().bank();
            return bank == null ? null : new SiteInfoBank(bank.name(), bank.accountNumber(), bank.accountName());
        }
    }

    private String newCode() {
        while (true) {
            StringBuilder code = new StringBuilder(CODE_PREFIX);
            for (int i = 0; i < CODE_LENGTH; i++) {
                code.append(CODE_LETTERS.charAt(RANDOM.nextInt(CODE_LETTERS.length())));
            }
            if (!repository.existsByCode(code.toString())) {
                return code.toString();
            }
        }
    }

    private static boolean notActivated(User user) {
        return user.getPasswordHash() == null && user.getGoogleSub() == null;
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy đơn ghi danh này.");
    }

    private LocalDateTime now() {
        return LocalDateTime.now(serverClock).truncatedTo(ChronoUnit.MICROS);
    }
}
