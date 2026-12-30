package com.bynexlabs.bankingbackend.interfaces;

import com.bynexlabs.bankingbackend.DTO.sms.SmsResponse;

import java.util.List;

public interface SmsInterface {
    SmsResponse sendBulkSms(String message, List<String> recipient);
    SmsResponse sendSms(String message, String recipient);

    /**
     * Every SMS to staff or members opens "Dear {first name}," with the name as stored (owner,
     * 2026-12-30). A message starting with an ordinary word ("Your ...") goes on in lower case;
     * one starting with "GHS" stays as it is. No name, no greeting.
     */
    static String dear(String firstName, String message) {
        if (firstName == null || firstName.isBlank()) {
            return message;
        }
        return "Dear " + firstName.trim() + ", " + continuing(message);
    }

    private static String continuing(String message) {
        boolean ordinaryWord = message.length() > 1 && Character.isUpperCase(message.charAt(0))
                && Character.isLowerCase(message.charAt(1));
        return ordinaryWord ? Character.toLowerCase(message.charAt(0)) + message.substring(1) : message;
    }
}
