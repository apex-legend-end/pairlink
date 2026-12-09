import AppKit
import Combine
import ServiceManagement
import SwiftUI

final class AppDelegate: NSObject, NSApplicationDelegate, NSMenuDelegate {
    private var statusItem: NSStatusItem?
    private let statusLineItem = NSMenuItem(title: "Starting...", action: nil, keyEquivalent: "")
    private let clipboardItem = NSMenuItem()
    private let loginItem = NSMenuItem()
    private var messagesWindow: NSWindow?
    private var cancellables = Set<AnyCancellable>()
    private let hub = Hub.shared

    func applicationDidFinishLaunching(_ notification: Notification) {
        Notifier.shared.setup()
        _ = Secret.code()
        buildMenu()
        hub.start()
        hub.$connected
            .receive(on: DispatchQueue.main)
            .sink { [weak self] _ in self?.updateIcon() }
            .store(in: &cancellables)
        updateIcon()
        if Secret.justCreated {
            // First time ever: show the code straight away so the phone can be paired.
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.8) { [weak self] in
                self?.showPairingCode()
            }
        }
    }

    // MARK: menu

    private func menuItem(_ title: String, _ action: Selector) -> NSMenuItem {
        let item = NSMenuItem(title: title, action: action, keyEquivalent: "")
        item.target = self
        return item
    }

    private func buildMenu() {
        let item = NSStatusBar.system.statusItem(withLength: NSStatusItem.variableLength)
        statusItem = item

        let menu = NSMenu()
        menu.delegate = self
        statusLineItem.isEnabled = false
        menu.addItem(statusLineItem)
        menu.addItem(NSMenuItem.separator())
        menu.addItem(menuItem("Messages…", #selector(openMessages)))
        menu.addItem(menuItem("Send File to Phone…", #selector(sendFiles)))
        menu.addItem(menuItem("Send Clipboard to Phone Now", #selector(sendClipboard)))
        menu.addItem(menuItem("Open Copied Link on Phone", #selector(sendLink)))
        menu.addItem(NSMenuItem.separator())
        clipboardItem.title = "Share Clipboard Automatically"
        clipboardItem.action = #selector(toggleClipboard)
        clipboardItem.target = self
        menu.addItem(clipboardItem)
        loginItem.title = "Open Pairlink at Login"
        loginItem.action = #selector(toggleLogin)
        loginItem.target = self
        menu.addItem(loginItem)
        menu.addItem(menuItem("Show Pairing Code…", #selector(showPairingCodeAction)))
        menu.addItem(menuItem("Open Pairlink Folder", #selector(openFolder)))
        menu.addItem(NSMenuItem.separator())
        menu.addItem(menuItem("Quit Pairlink", #selector(quit)))
        item.menu = menu
    }

    func menuNeedsUpdate(_ menu: NSMenu) {
        statusLineItem.title = hub.statusLine
        clipboardItem.state = hub.shareClipboard ? .on : .off
        loginItem.state = (SMAppService.mainApp.status == .enabled) ? .on : .off
    }

    private func updateIcon() {
        let name = hub.connected ? "iphone.radiowaves.left.and.right" : "iphone"
        let image = NSImage(systemSymbolName: name, accessibilityDescription: "Pairlink")
            ?? NSImage(systemSymbolName: "iphone", accessibilityDescription: "Pairlink")
        image?.isTemplate = true
        statusItem?.button?.image = image
        statusItem?.button?.title = (image == nil) ? "PL" : ""
    }

    // MARK: actions

    @objc private func openMessages() {
        if messagesWindow == nil {
            let host = NSHostingController(rootView: MessagesView(hub: hub))
            let window = NSWindow(contentViewController: host)
            window.title = "Pairlink Messages"
            window.styleMask = [.titled, .closable, .miniaturizable, .resizable]
            window.setContentSize(NSSize(width: 820, height: 560))
            window.isReleasedWhenClosed = false
            window.center()
            messagesWindow = window
        }
        NSApp.activate(ignoringOtherApps: true)
        messagesWindow?.makeKeyAndOrderFront(nil)
    }

    @objc private func sendFiles() { hub.chooseFilesToSend() }

    @objc private func sendClipboard() { hub.sendClipboardNow() }

    @objc private func sendLink() { hub.sendLinkFromClipboard() }

    @objc private func toggleClipboard() { hub.shareClipboard = !hub.shareClipboard }

    @objc private func toggleLogin() {
        do {
            if SMAppService.mainApp.status == .enabled {
                try SMAppService.mainApp.unregister()
            } else {
                try SMAppService.mainApp.register()
            }
        } catch {
            Hub.alert(
                "Could not change this setting",
                "\(error.localizedDescription)\n\nYou can also add Pairlink yourself in System Settings > General > Login Items."
            )
        }
    }

    @objc private func showPairingCodeAction() { showPairingCode() }

    private func showPairingCode() {
        NSApp.activate(ignoringOtherApps: true)
        let code = Secret.code()
        let alert = NSAlert()
        alert.messageText = "Your pairing code"
        alert.informativeText = "On your phone, open Pairlink and type this code into step 1. Your Mac and phone must be on the same Wi-Fi."
        let label = NSTextField(labelWithString: code)
        label.font = NSFont.monospacedSystemFont(ofSize: 28, weight: .semibold)
        label.isSelectable = true
        label.alignment = .center
        label.frame = NSRect(x: 0, y: 0, width: 340, height: 40)
        alert.accessoryView = label
        alert.addButton(withTitle: "Done")
        alert.addButton(withTitle: "Copy Code")
        alert.addButton(withTitle: "Make a New Code…")
        let response = alert.runModal()
        if response == .alertSecondButtonReturn {
            hub.clipboard.set(code)
        } else if response == .alertThirdButtonReturn {
            let confirm = NSAlert()
            confirm.messageText = "Make a new pairing code?"
            confirm.informativeText = "Your phone will be disconnected until you type the new code into it."
            confirm.addButton(withTitle: "Make New Code")
            confirm.addButton(withTitle: "Cancel")
            if confirm.runModal() == .alertFirstButtonReturn {
                Secret.regenerate()
                hub.disconnectPhone()
                showPairingCode()
            }
        }
    }

    @objc private func openFolder() {
        try? FileManager.default.createDirectory(at: Hub.inbox, withIntermediateDirectories: true)
        NSWorkspace.shared.open(Hub.inbox)
    }

    @objc private func quit() { NSApp.terminate(nil) }
}

if CommandLine.arguments.contains("--selftest") {
    let passed = SelfTest.run()
    print(passed ? "ALL CHECKS PASSED" : "SOME CHECKS FAILED")
    exit(passed ? 0 : 1)
}

let application = NSApplication.shared
let appDelegate = AppDelegate()
application.delegate = appDelegate
application.setActivationPolicy(.accessory)
application.run()
