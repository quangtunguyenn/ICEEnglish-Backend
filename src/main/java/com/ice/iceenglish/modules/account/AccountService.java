package com.ice.iceenglish.modules.account;

import com.ice.iceenglish.core.mail.Mail;
import com.ice.iceenglish.core.mail.Mailer;
import com.ice.iceenglish.core.security.JwtService;
import com.ice.iceenglish.modules.account.AccountDtos.LinkInfo;
import com.ice.iceenglish.modules.account.AccountDtos.RegisterRequest;
import com.ice.iceenglish.modules.account.AccountDtos.Session;
import com.ice.iceenglish.modules.account.AccountDtos.UpdateRequest;
import com.ice.iceenglish.modules.account.AccountLink.Purpose;
import com.ice.iceenglish.modules.consultation.LeadNotifier;
import com.ice.iceenglish.modules.site.EventCounter;
import com.ice.iceenglish.modules.site.SiteSettingsService;
import com.ice.iceenglish.modules.users.entity.User;
import com.ice.iceenglish.modules.users.repository.UserRepository;
import com.ice.iceenglish.modules.users.service.LoginProtection;
import com.ice.iceenglish.modules.users.service.StudentManagementService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

/** Tự đăng ký, đăng nhập Google, quên mật khẩu và tự quản lý tài khoản. */
@Service
public class AccountService {

    static final Duration RESET_VALID = Duration.ofHours(2);
    static final Duration INVITE_VALID = Duration.ofDays(30);
    private static final Duration VERIFY_VALID = Duration.ofDays(7);

    private final UserRepository users;
    private final StudentManagementService students;
    private final PasswordEncoder passwordEncoder;
    private final LoginProtection loginProtection;
    private final JwtService jwtService;
    private final AccountLinks links;
    private final GoogleTokenVerifier google;
    private final UnsubscribeTokens unsubscribeTokens;
    private final SiteSettingsService site;
    private final Mailer mailer;
    private final LeadNotifier notifier;
    private final EventCounter events;
    private final Clock serverClock;
    private final TransactionTemplate tx;
    private final String siteUrl;

    public AccountService(UserRepository users, StudentManagementService students, PasswordEncoder passwordEncoder,
            LoginProtection loginProtection, JwtService jwtService, AccountLinks links, GoogleTokenVerifier google,
            UnsubscribeTokens unsubscribeTokens, SiteSettingsService site,
            Mailer mailer, LeadNotifier notifier, EventCounter events, Clock serverClock,
            PlatformTransactionManager transactions,
            @Value("${app.site-url:https://iceenglish.vn}") String siteUrl) {
        this.users = users;
        this.students = students;
        this.passwordEncoder = passwordEncoder;
        this.loginProtection = loginProtection;
        this.jwtService = jwtService;
        this.links = links;
        this.google = google;
        this.unsubscribeTokens = unsubscribeTokens;
        this.site = site;
        this.mailer = mailer;
        this.notifier = notifier;
        this.events = events;
        this.serverClock = serverClock;
        this.tx = new TransactionTemplate(transactions);
        this.siteUrl = siteUrl;
    }

    public Session register(RegisterRequest input) {
        String fullName = AccountRules.fullName(input.fullName());
        String email = AccountRules.email(input.email());
        AccountRules.password(input.password(), AccountRules.LEARNER_PASSWORD);
        if (users.existsByEmail(email)) {
            throw emailTaken();
        }
        // Băm mật khẩu tốn CPU nên làm trước khi mở transaction, tránh giữ kết nối database.
        String hash = loginProtection.hash(() -> passwordEncoder.encode(input.password()));
        User user;
        try {
            user = users.save(User.builder().username(freeUsername()).email(email).passwordHash(hash).fullName(fullName)
                    .role("MEMBER").lastSeenAt(now()).build());
        } catch (DataIntegrityViolationException sameEmailJustRegistered) {
            throw emailTaken();
        }
        events.count("signup");
        sendVerification(user, true);
        return session(user, true);
    }

    public Session google(String credential) {
        String clientId = site.googleClientId();
        if (clientId == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Trang chưa bật đăng nhập bằng Google.");
        }
        GoogleTokenVerifier.Identity identity = google.verify(credential, clientId);
        GoogleAccount account;
        try {
            account = tx.execute(status -> findOrCreate(identity));
        } catch (DataIntegrityViolationException sameAccountJustCreated) {
            // Bấm hai lần hoặc mở hai thẻ cùng lúc: lần sau tìm thấy tài khoản lần trước vừa tạo.
            account = tx.execute(status -> findOrCreate(identity));
        }
        User user = account.user();
        if (!Boolean.TRUE.equals(user.getIsActive())) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Tài khoản đã bị vô hiệu hóa.");
        }
        if (account.created()) {
            events.count("signup");
        }
        return session(user, account.created());
    }

    private record GoogleAccount(User user, boolean created) {
    }

    private GoogleAccount findOrCreate(GoogleTokenVerifier.Identity identity) {
        User known = users.findByGoogleSub(identity.subject()).orElse(null);
        if (known != null) {
            return new GoogleAccount(known, false);
        }
        User sameEmail = users.findByEmailForUpdate(identity.email()).orElse(null);
        if (sameEmail != null && !Boolean.TRUE.equals(sameEmail.getEmailVerified())
                && !"MEMBER".equals(sameEmail.getRole())) {
            // Học viên gõ nhầm email của người khác: gỡ email đó ra chứ không trao tài khoản học viên cho họ.
            sameEmail.setEmail(null);
            users.saveAndFlush(sameEmail);
            sameEmail = null;
        }
        if (sameEmail != null) {
            if (!Boolean.TRUE.equals(sameEmail.getEmailVerified())) {
                // Người đặt mật khẩu trước đó chưa chứng minh là chủ email, nên mật khẩu ấy không còn dùng được.
                sameEmail.setPasswordHash(null);
                sameEmail.setSessionsValidFrom(nowSeconds());
                handToOwner(sameEmail);
            }
            sameEmail.setGoogleSub(identity.subject());
            return new GoogleAccount(users.save(sameEmail), false);
        }
        return new GoogleAccount(users.save(User.builder().username(freeUsername()).email(identity.email())
                .emailVerified(true).googleSub(identity.subject()).fullName(displayName(identity))
                .role("MEMBER").lastSeenAt(now()).build()), true);
    }

    /** Chủ hộp thư vừa nhận tài khoản: người giữ nó trước đó không còn vào hay xem báo cáo được. */
    private static void handToOwner(User user) {
        user.setEmailVerified(true);
        user.setGoogleSub(null);
        user.setReportToken(null);
    }

    /** Luôn trả lời như nhau dù email có tài khoản hay không, để không ai dò được danh sách học sinh. */
    public void forgotPassword(String rawEmail) {
        String email = AccountRules.email(rawEmail);
        if (!mailer.isEnabled()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Trang chưa gửi được email. Bạn gọi ICE để nhận đường dẫn đặt lại mật khẩu.");
        }
        // Học viên và nhân sự có thể gõ nhầm email của người khác, nên chỉ gửi khi họ đã xác nhận địa chỉ. Tài khoản
        // miễn phí thì mở được thư này cũng là bằng chứng.
        users.findByEmail(email).filter(user -> Boolean.TRUE.equals(user.getIsActive())
                && ("MEMBER".equals(user.getRole()) || Boolean.TRUE.equals(user.getEmailVerified()))).ifPresent(user -> {
            String token = links.issue(Purpose.RESET, user.getId(), email, RESET_VALID);
            mailer.send(email, Mail.about("Đặt lại mật khẩu ICE English")
                    .title("Đặt lại mật khẩu")
                    .paragraph("Chào " + user.getFullName() + ", bấm nút dưới đây để đặt mật khẩu mới. "
                            + "Đường dẫn dùng được một lần, trong 2 giờ.")
                    .button("Đặt mật khẩu mới", linkUrl(token))
                    .small("Nếu bạn không yêu cầu, cứ bỏ qua thư này, mật khẩu cũ vẫn giữ nguyên.").build(),
                    Mailer.Priority.ESSENTIAL);
        });
    }

    public LinkInfo inspectLink(String token) {
        AccountLink link = links.inspect(token);
        User user = link.getUserId() == null ? null : users.findById(link.getUserId()).orElse(null);
        boolean needsUsername = link.getPurpose() == Purpose.ACTIVATE || link.getPurpose() == Purpose.ADMIN_SETUP;
        String suggested = needsUsername && user != null && user.getPhone() != null ? user.getPhone() : null;
        return new LinkInfo(link.getPurpose().name(), user == null ? null : user.getFullName(), suggested,
                minPassword(link, user), link.getExpiresAt());
    }

    /** Đặt mật khẩu qua đường dẫn một lần, rồi đăng nhập luôn. */
    public Session useLink(String token, String rawUsername, String password) {
        AccountLink link = links.inspect(token);
        if (link.getPurpose() == Purpose.VERIFY_EMAIL) {
            throw AccountRules.badRequest("Đường dẫn này chỉ để xác nhận email.");
        }
        User owner = link.getUserId() == null ? null : users.findById(link.getUserId()).orElse(null);
        AccountRules.password(password, minPassword(link, owner));
        String username = link.getPurpose() == Purpose.RESET ? null : AccountRules.username(rawUsername);
        String hash = loginProtection.hash(() -> passwordEncoder.encode(password));

        User saved;
        try {
            saved = tx.execute(status -> {
                AccountLink used = links.consume(token);
                User user = used.getPurpose() == Purpose.ADMIN_SETUP
                        ? User.builder().role("ADMIN").fullName("Quản trị viên").build()
                        : users.findByIdForUpdate(used.getUserId()).orElseThrow(() ->
                                new ResponseStatusException(HttpStatus.GONE, "Tài khoản này không còn nữa."));
                if (username != null && !username.equals(user.getUsername())) {
                    if (users.existsByUsername(username)) {
                        throw new ResponseStatusException(HttpStatus.CONFLICT,
                                "Tên đăng nhập này đã có người dùng, bạn chọn tên khác nhé.");
                    }
                    user.setUsername(username);
                }
                user.setPasswordHash(hash);
                user.setSessionsValidFrom(nowSeconds());
                if (used.getEmail() != null && used.getEmail().equals(user.getEmail())
                        && !Boolean.TRUE.equals(user.getEmailVerified())) {
                    handToOwner(user);
                }
                User stored = users.saveAndFlush(user);
                links.retireAll(stored.getId());
                return stored;
            });
        } catch (DataIntegrityViolationException usernameJustTaken) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Tên đăng nhập này đã có người dùng, bạn chọn tên khác nhé.");
        }
        loginProtection.clearFailures(saved.getUsername());
        if (link.getPurpose() == Purpose.ADMIN_SETUP) {
            notifier.message("Một tài khoản quản trị mới vừa được tạo trên website ICE English. "
                    + "Nếu không phải người của ICE làm, hãy kiểm tra ngay.");
        }
        if (!Boolean.TRUE.equals(saved.getIsActive())) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Tài khoản đã bị vô hiệu hóa.");
        }
        if (link.getPurpose() == Purpose.ACTIVATE) {
            askToVerifyEmail(saved);
        }
        return session(saved, link.getPurpose() != Purpose.RESET);
    }

    @Transactional
    public void verifyEmail(String token) {
        AccountLink link = links.inspect(token);
        if (link.getPurpose() != Purpose.VERIFY_EMAIL) {
            throw AccountRules.badRequest("Đường dẫn này không dùng để xác nhận email.");
        }
        links.consume(token);
        users.findByIdForUpdate(link.getUserId())
                .filter(user -> link.getEmail().equals(user.getEmail()))
                .ifPresent(user -> user.setEmailVerified(true));
    }

    @Transactional
    public void unsubscribe(String token) {
        UUID userId = unsubscribeTokens.read(token).orElseThrow(() -> AccountRules.badRequest("Đường dẫn tắt thư chưa đúng."));
        users.findByIdForUpdate(userId).ifPresent(user -> user.setWeeklyEmail(false));
    }

    @Transactional
    public void update(String username, UpdateRequest input) {
        User user = require(username);
        if (input.fullName() != null) {
            user.setFullName(AccountRules.fullName(input.fullName()));
        }
        if (input.phone() != null) {
            user.setPhone(input.phone().isBlank() ? null : AccountRules.phone(input.phone()));
        }
        if (input.weeklyEmail() != null) {
            user.setWeeklyEmail(input.weeklyEmail());
        }
        if (input.avatar() != null) {
            user.setAvatar(input.avatar().isEmpty() ? null : AccountRules.avatar(input.avatar()));
        }
    }

    /** Đổi mật khẩu đang dùng, hoặc đặt mật khẩu đầu tiên cho tài khoản Google. */
    public Session changePassword(String username, String current, String next) {
        User user = require(username);
        AccountRules.password(next, minPassword(user));
        assertPassword(user, current);
        String hash = loginProtection.hash(() -> passwordEncoder.encode(next));
        User saved = tx.execute(status -> {
            User locked = lockUnchanged(user);
            locked.setPasswordHash(hash);
            locked.setSessionsValidFrom(nowSeconds());
            links.retireAll(locked.getId());
            return users.save(locked);
        });
        return session(saved, false);
    }

    /** Thêm hoặc đổi email. Cần mật khẩu vì ai giữ email là đặt lại được mật khẩu. */
    public void changeEmail(String username, String rawEmail, String password) {
        String email = AccountRules.email(rawEmail);
        User user = require(username);
        assertPassword(user, password);
        User saved;
        try {
            saved = tx.execute(status -> {
                User locked = lockUnchanged(user);
                if (!email.equals(locked.getEmail())) {
                    if (users.existsByEmail(email)) {
                        throw emailTaken();
                    }
                    locked.setEmail(email);
                    locked.setEmailVerified(false);
                }
                return locked;
            });
        } catch (DataIntegrityViolationException sameEmailJustUsed) {
            throw emailTaken();
        }
        sendVerification(saved, false);
    }

    /** Băm mật khẩu mất cả giây, nên sau đó phải đọc lại tài khoản và chắc rằng mật khẩu vừa kiểm tra vẫn còn dùng. */
    private User lockUnchanged(User checked) {
        User locked = users.findByIdForUpdate(checked.getId()).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Phiên đăng nhập không còn hợp lệ."));
        if (!Objects.equals(locked.getPasswordHash(), checked.getPasswordHash())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Mật khẩu vừa được đổi ở nơi khác, bạn đăng nhập lại rồi thử nhé.");
        }
        return locked;
    }

    public void resendVerification(String username) {
        User user = require(username);
        if (user.getEmail() == null) {
            throw AccountRules.badRequest("Tài khoản chưa có email.");
        }
        if (!mailer.isEnabled()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Trang chưa gửi được email, bạn thử lại sau nhé.");
        }
        askToVerifyEmail(user);
    }

    void askToVerifyEmail(User user) {
        if (!Boolean.TRUE.equals(user.getEmailVerified())) {
            sendVerification(user, false);
        }
    }

    /** Người dùng miễn phí tự xóa được mọi thứ. Học viên đã đóng học phí thì liên hệ ICE để tránh xóa nhầm. */
    @Transactional
    public void deleteOwn(String username) {
        User user = users.findByUsernameForUpdate(username).orElseThrow(AccountService::sessionGone);
        if (!"MEMBER".equals(user.getRole())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Bạn gọi ICE để xóa tài khoản học viên nhé.");
        }
        students.deleteWithWork(user);
    }

    private void sendVerification(User user, boolean welcome) {
        if (!mailer.isEnabled() || user.getEmail() == null) {
            return;
        }
        String token = links.issue(Purpose.VERIFY_EMAIL, user.getId(), user.getEmail(), VERIFY_VALID);
        String url = siteUrl + "/xac-nhan-email#" + token;
        Mail.Builder mail = welcome
                ? Mail.about("Chào mừng bạn tới ICE English").title("Chào " + user.getFullName() + "!")
                        .paragraph("Tài khoản miễn phí của bạn đã sẵn sàng: điểm từng đề, từ vựng đã lưu và sổ câu sai "
                                + "giờ theo bạn trên mọi máy.")
                        .paragraph("Bấm nút dưới đây để xác nhận email, phòng khi bạn quên mật khẩu.")
                : Mail.about("Xác nhận email ICE English").title("Xác nhận email của bạn")
                        .paragraph("Bấm nút dưới đây để xác nhận đây là email của bạn. Đường dẫn dùng được trong 7 ngày.");
        mailer.send(user.getEmail(), mail.button("Xác nhận email", url)
                .small("Nếu bạn không tạo tài khoản ở ICE English, cứ bỏ qua thư này.").build(), Mailer.Priority.NORMAL);
    }

    String linkUrl(String token) {
        // Mã nằm sau dấu # nên trình duyệt không gửi nó lên máy chủ hay cho trang khác.
        return siteUrl + "/kich-hoat#" + token;
    }

    Session session(User user, boolean created) {
        String role = user.getRole().trim().toUpperCase(Locale.ROOT);
        return new Session(jwtService.generateToken(user.getUsername(), role, user.getId()), role, created);
    }

    private void assertPassword(User user, String password) {
        if (user.getPasswordHash() == null) {
            return;
        }
        loginProtection.assertNotLocked(user.getUsername());
        if (password == null || !loginProtection.verify(() -> passwordEncoder.matches(password, user.getPasswordHash()))) {
            loginProtection.recordFailure(user.getUsername());
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Mật khẩu hiện tại chưa đúng.");
        }
        loginProtection.clearFailures(user.getUsername());
    }

    private User require(String username) {
        return users.findByUsername(username).orElseThrow(AccountService::sessionGone);
    }

    private static ResponseStatusException sessionGone() {
        return new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Phiên đăng nhập không còn hợp lệ.");
    }

    private static int minPassword(AccountLink link, User user) {
        return link.getPurpose() == Purpose.ADMIN_SETUP ? AccountRules.STAFF_PASSWORD : minPassword(user);
    }

    private static int minPassword(User user) {
        boolean staff = user != null && ("ADMIN".equals(user.getRole()) || "TEACHER".equals(user.getRole()));
        return staff ? AccountRules.STAFF_PASSWORD : AccountRules.LEARNER_PASSWORD;
    }

    /** Tên đăng nhập máy tự đặt; tài khoản miễn phí đăng nhập bằng email nên không cần nhớ tên này. */
    String freeUsername() {
        String username;
        do {
            username = "ice-" + UUID.randomUUID().toString().substring(0, 13);
        } while (users.existsByUsername(username));
        return username;
    }

    private static String displayName(GoogleTokenVerifier.Identity identity) {
        String name = identity.fullName() == null ? "" : identity.fullName().trim();
        if (name.isEmpty()) {
            name = identity.email().substring(0, identity.email().indexOf('@'));
        }
        return name.length() <= 100 ? name : name.substring(0, 100);
    }

    private static ResponseStatusException emailTaken() {
        return new ResponseStatusException(HttpStatus.CONFLICT,
                "Email này đã có tài khoản. Bạn đăng nhập, hoặc bấm Quên mật khẩu nếu không nhớ.");
    }

    private LocalDateTime now() {
        return LocalDateTime.now(serverClock).truncatedTo(ChronoUnit.MICROS);
    }

    /** Thời điểm cấp phiên trong JWT chỉ chính xác tới giây. */
    private LocalDateTime nowSeconds() {
        return LocalDateTime.now(serverClock).truncatedTo(ChronoUnit.SECONDS);
    }
}
