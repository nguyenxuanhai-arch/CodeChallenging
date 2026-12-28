package com.codechallenge.auth.mail;

import com.codechallenge.auth.error.AuthError;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class ProofMailer {
    private final ObjectProvider<JavaMailSender> senders;

    public void send(String email, String purpose, String proof) {
        var sender = senders.getIfAvailable();
        if (sender == null) throw AuthError.unavailable();
        SimpleMailMessage msg = new SimpleMailMessage();
        msg.setTo(email);
        msg.setSubject(purpose.equals("VERIFY") ? "Xác minh tài khoản" : "Đặt lại mật khẩu");
        msg.setText("Mã dùng một lần trong 15 phút: " + proof);
        try {
            sender.send(msg);
        } catch (org.springframework.mail.MailException e) {
            throw AuthError.unavailable();
        }
    }
}
