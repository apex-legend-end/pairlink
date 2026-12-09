import SwiftUI
import UniformTypeIdentifiers

/// The "Messages" window: plain text messages (SMS) from the phone, and a drop zone for files.
struct MessagesView: View {
    @ObservedObject var hub: Hub
    @State private var draft = ""
    @State private var showNew = false
    @State private var newTo = ""
    @State private var newBody = ""
    @State private var dropping = false

    var body: some View {
        NavigationSplitView {
            VStack(spacing: 0) {
                List(hub.threads, selection: $hub.openThreadID) { thread in
                    VStack(alignment: .leading, spacing: 2) {
                        Text(thread.title).font(.headline).lineLimit(1)
                        Text(thread.snippet).font(.caption).foregroundColor(.secondary).lineLimit(1)
                    }
                    .padding(.vertical, 2)
                    .tag(thread.id)
                }
                if !hub.smsNote.isEmpty {
                    Text(hub.smsNote)
                        .font(.caption)
                        .foregroundColor(.secondary)
                        .padding(10)
                        .frame(maxWidth: .infinity, alignment: .leading)
                }
            }
            .navigationSplitViewColumnWidth(min: 200, ideal: 240, max: 320)
            .toolbar {
                ToolbarItemGroup {
                    Button(action: { hub.loadThreads() }) { Image(systemName: "arrow.clockwise") }
                        .help("Refresh")
                    Button(action: { showNew = true }) { Image(systemName: "square.and.pencil") }
                        .help("New text message")
                }
            }
        } detail: {
            if hub.openThreadID == nil {
                VStack(spacing: 8) {
                    Image(systemName: "message").font(.largeTitle).foregroundColor(.secondary)
                    Text("Pick a conversation").foregroundColor(.secondary)
                    Text("Drop a file anywhere in this window to send it to your phone.")
                        .font(.caption).foregroundColor(.secondary)
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else {
                conversation
            }
        }
        .frame(minWidth: 640, minHeight: 420)
        .overlay(
            RoundedRectangle(cornerRadius: 8)
                .stroke(Color.accentColor, lineWidth: dropping ? 3 : 0)
                .padding(2)
                .allowsHitTesting(false)
        )
        .onDrop(of: [UTType.fileURL], isTargeted: $dropping) { providers in
            for provider in providers {
                _ = provider.loadObject(ofClass: URL.self) { url, _ in
                    if let url = url {
                        DispatchQueue.main.async { hub.sendFile(url) }
                    }
                }
            }
            return true
        }
        .onAppear { hub.loadThreads() }
        .onChange(of: hub.connected) { isConnected in
            if isConnected { hub.loadThreads() }
        }
        .onChange(of: hub.openThreadID) { id in
            hub.openThread(id)
        }
        .sheet(isPresented: $showNew) { newMessageSheet }
    }

    private var conversation: some View {
        VStack(spacing: 0) {
            ScrollViewReader { proxy in
                ScrollView {
                    LazyVStack(spacing: 6) {
                        ForEach(hub.messages) { message in
                            HStack {
                                if message.out { Spacer(minLength: 60) }
                                Text(message.body)
                                    .textSelection(.enabled)
                                    .padding(8)
                                    .foregroundColor(message.out ? .white : .primary)
                                    .background(message.out ? Color.accentColor : Color.gray.opacity(0.25))
                                    .cornerRadius(12)
                                if !message.out { Spacer(minLength: 60) }
                            }
                            .id(message.id)
                        }
                    }
                    .padding()
                }
                .onChange(of: hub.messages.count) { _ in
                    if let last = hub.messages.last {
                        proxy.scrollTo(last.id, anchor: .bottom)
                    }
                }
            }
            Divider()
            HStack {
                TextField("Text message", text: $draft)
                    .textFieldStyle(.roundedBorder)
                    .onSubmit { sendDraft() }
                Button("Send") { sendDraft() }
                    .disabled(draft.trimmingCharacters(in: .whitespaces).isEmpty)
            }
            .padding(10)
            Text("Texts sent from the Mac go out as plain SMS and may not appear in your phone's Messages app.")
                .font(.caption2)
                .foregroundColor(.secondary)
                .padding(.bottom, 8)
        }
        .navigationTitle(hub.openThreadTitle)
    }

    private var newMessageSheet: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text("New text message").font(.headline)
            TextField("Phone number", text: $newTo)
                .textFieldStyle(.roundedBorder)
            TextEditor(text: $newBody)
                .frame(height: 90)
                .border(Color.gray.opacity(0.4))
            HStack {
                Spacer()
                Button("Cancel") { showNew = false }
                Button("Send") {
                    hub.sendSms(to: newTo, body: newBody)
                    newTo = ""
                    newBody = ""
                    showNew = false
                }
                .keyboardShortcut(.defaultAction)
            }
        }
        .padding(20)
        .frame(width: 360)
    }

    private func sendDraft() {
        let text = draft.trimmingCharacters(in: .whitespacesAndNewlines)
        if text.isEmpty { return }
        let addr = hub.threads.first(where: { $0.id == hub.openThreadID })?.addr ?? ""
        hub.sendSms(to: addr, body: text)
        draft = ""
    }
}
