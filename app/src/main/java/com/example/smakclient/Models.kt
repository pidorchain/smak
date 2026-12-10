package com.example.smakclient

data class Account(
    val email: String,
    val password: String,
    val host: String = "imap.smakmail.com",
    val port: Int = 993
)

data class MailItem(
    val uid: Long,
    val from: String,
    val subject: String,
    val preview: String,
    val dateMillis: Long,
    val seen: Boolean,
    val code: String?
)

data class Attachment(val index: Int, val name: String, val size: Int)

data class MailDetail(val uid: Long, val html: String, val attachments: List<Attachment>)
