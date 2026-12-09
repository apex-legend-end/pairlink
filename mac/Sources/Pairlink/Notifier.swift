import Foundation
import AppKit
import UserNotifications

/// Shows the phone's notifications as normal Mac notifications, with a Reply box when the
/// phone's app allows replying (WhatsApp, Messages, Telegram and so on).
final class Notifier: NSObject, UNUserNotificationCenterDelegate {
    static let shared = Notifier()

    private var center: UNUserNotificationCenter? {
        // Notifications only work when the app runs as a proper .app bundle.
        if Bundle.main.bundleIdentifier == nil { return nil }
        return UNUserNotificationCenter.current()
    }

    func setup() {
        guard let center = center else { return }
        center.delegate = self
        let reply = UNTextInputNotificationAction(
            identifier: "reply",
            title: "Reply",
            options: [],
            textInputButtonTitle: "Send",
            textInputPlaceholder: "Reply from your Mac"
        )
        let dismiss = UNNotificationAction(identifier: "dismiss", title: "Dismiss on phone", options: [])
        let withReply = UNNotificationCategory(identifier: "phone.reply", actions: [reply, dismiss], intentIdentifiers: [], options: [])
        let plain = UNNotificationCategory(identifier: "phone.plain", actions: [dismiss], intentIdentifiers: [], options: [])
        center.setNotificationCategories([withReply, plain])
        center.requestAuthorization(options: [.alert, .sound]) { _, _ in }
    }

    /// A notification that came from the phone.
    func show(id: String, app: String, title: String, text: String, canReply: Bool, quiet: Bool) {
        guard let center = center else { return }
        let content = UNMutableNotificationContent()
        if title.isEmpty {
            content.title = app
        } else {
            content.title = title
            content.subtitle = app
        }
        content.body = text
        content.categoryIdentifier = canReply ? "phone.reply" : "phone.plain"
        content.userInfo = ["phoneID": id]
        if quiet {
            content.interruptionLevel = .passive
        } else {
            content.sound = UNNotificationSound.default
        }
        center.add(UNNotificationRequest(identifier: id, content: content, trigger: nil))
    }

    /// The phone cleared this notification, so clear it here too.
    func remove(id: String) {
        guard let center = center else { return }
        center.removeDeliveredNotifications(withIdentifiers: [id])
    }

    /// A message from Pairlink itself (a file arrived, and so on).
    func post(title: String, body: String, path: String? = nil) {
        guard let center = center else { return }
        let content = UNMutableNotificationContent()
        content.title = title
        content.body = body
        if let path = path { content.userInfo = ["path": path] }
        center.add(UNNotificationRequest(identifier: UUID().uuidString, content: content, trigger: nil))
    }

    // MARK: UNUserNotificationCenterDelegate

    func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        willPresent notification: UNNotification,
        withCompletionHandler completionHandler: @escaping (UNNotificationPresentationOptions) -> Void
    ) {
        completionHandler([.banner, .list, .sound])
    }

    func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        didReceive response: UNNotificationResponse,
        withCompletionHandler completionHandler: @escaping () -> Void
    ) {
        let info = response.notification.request.content.userInfo
        let phoneID = info["phoneID"] as? String
        let path = info["path"] as? String
        let action = response.actionIdentifier
        var typed: String?
        if let textResponse = response as? UNTextInputNotificationResponse {
            typed = textResponse.userText
        }
        DispatchQueue.main.async {
            if action == "reply", let phoneID = phoneID, let typed = typed {
                Hub.shared.reply(id: phoneID, text: typed)
            } else if action == "dismiss", let phoneID = phoneID {
                Hub.shared.dismissOnPhone(id: phoneID)
            } else if action == UNNotificationDefaultActionIdentifier, let path = path {
                NSWorkspace.shared.activateFileViewerSelecting([URL(fileURLWithPath: path)])
            }
        }
        completionHandler()
    }
}
