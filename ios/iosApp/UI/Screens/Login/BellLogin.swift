// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import SwiftUI
import UIKit
import ImageIO

struct BellLogin: View {
    let model: BellModel
    var adding: Bool = false
    var embedded: Bool = false
    @Environment(\.openURL) private var openURL
    @Environment(\.dismiss) private var dismiss
    @State private var address = ""
    @State private var username = ""
    @State private var password = ""
    @State private var service = ServerKind.automatic
    @State private var detected: ServerKind?
    @State private var detecting = false
    private var selected: ServerKind? { service == .automatic ? detected : service }
    private var server: String { address.trimmingCharacters(in: .whitespacesAndNewlines) }
    private struct Probe: Equatable { let server: String; let service: ServerKind }
    @State private var choices: [AccountChoice] = []
    @State private var saved: [AccountChoice] = []
    @State private var task: Task<Void, Never>?
    @State private var loginAttempt: UUID?
    @FocusState private var field: Field?
    private enum Field { case server, user, password }

    var body: some View {
        Group {
            if embedded {
                VStack(alignment: .leading, spacing: 22) {
                    credentials
                    actions
                    if selected == .plex && !choices.isEmpty { plexChoices }
                }.padding(.vertical, 8)
            } else { standalone }
        }
            .onChange(of: service) { _, _ in choices = []; password = ""; field = nil }
            .onChange(of: server) { _, _ in service = .automatic; detected = nil; choices = [] }
            .task(id: Probe(server: server, service: service)) {
                let target = server
                detected = nil
                detecting = !target.isEmpty && service == .automatic
                guard detecting else { return }
                do {
                    try await Task.sleep(for: .milliseconds(450))
                    let found = try await model.detectLoginProtocol(address: target)
                    guard !Task.isCancelled, target == server, service == .automatic else { return }
                    detected = found
                } catch { guard !Task.isCancelled else { return } }
                detecting = false
            }
            .task { if !adding { saved = (try? await model.savedAccounts()) ?? [] } }
            .onDisappear { cancelSignIn() }
    }

    private var standalone: some View {
        NavigationStack {
            GeometryReader { geometry in
                ScrollView {
                    VStack(alignment: .leading, spacing: 22) {
                        shellText("Bell")
                            .font(.largeTitle.bold()).accessibilityAddTraits(.isHeader)
                        shellText(adding ? "Add Server" : "Your music, everywhere.")
                            .font(.title3).foregroundStyle(.secondary)
                        credentials
                        actions
                        if selected == .plex && !choices.isEmpty { plexChoices }
                        if !adding && !saved.isEmpty { savedAccounts }
                    }
                    .padding(.horizontal, 20)
                    .padding(.top, max(0, 54 - geometry.safeAreaInsets.top) + 14)
                    .padding(.bottom, 32)
                    .frame(maxWidth: .infinity, alignment: .leading)
                }
            }
            .scrollDismissesKeyboard(.interactively)
            .background(Color(uiColor: .systemGroupedBackground))
            .toolbar {
                if adding {
                    ToolbarItem(placement: .cancellationAction) {
                        Button(shellString("Close")) { cancelSignIn(); dismiss() }.tint(.primary)
                    }
                }
            }
        }
        .tint(BellChrome.accent)
        .bellNavigationToolbarForeground()
    }

    private var credentials: some View {
        VStack(alignment: .leading, spacing: 0) {
            TextField(text: $address, prompt: shellText("Server address")) { shellText("Server address") }
                .keyboardType(.URL).textContentType(.URL)
                .textInputAutocapitalization(.never).autocorrectionDisabled()
                .focused($field, equals: .server)
                .submitLabel(selected == .plex ? .go : .next)
                .onSubmit { if selected == .plex { submit() } else { field = .user } }
                .frame(minHeight: 52)
            Divider()
            HStack {
                shellText("Server type")
                Spacer()
                Menu {
                    ForEach(ServerKind.allCases.filter { $0 != .automatic }) { value in
                        Button { service = value } label: {
                            if selected == value { Label(value.rawValue, systemImage: "checkmark") }
                            else { Text(verbatim: value.rawValue) }
                        }
                    }
                } label: {
                    HStack(spacing: 4) {
                        Text(verbatim: selected?.rawValue ?? shellString(detecting ? "Detecting…" : "Choose"))
                        Image(systemName: "chevron.up.chevron.down").font(.caption2)
                    }.foregroundStyle(.secondary)
                }
            }.frame(minHeight: 52)
            if selected != .plex {
                Divider()
                TextField(text: $username, prompt: shellText("Username")) { shellText("Username") }
                    .textContentType(.username).textInputAutocapitalization(.never).autocorrectionDisabled()
                    .focused($field, equals: .user).submitLabel(.next).onSubmit { field = .password }
                    .frame(minHeight: 52)
                Divider()
                SecureField(text: $password, prompt: shellText("Password")) { shellText("Password") }
                    .textContentType(.password).focused($field, equals: .password)
                    .submitLabel(.go).onSubmit(submit).frame(minHeight: 52)
            }
        }.padding(.horizontal, 20)
            .background(Color(uiColor: .secondarySystemGroupedBackground), in: .rect(cornerRadius: 26))
            .disabled(model.isSigningIn)
            .accessibilityHint(shellText(service == .plex ? "Leave the address empty to choose from your Plex servers." : "Use HTTPS for servers outside your local network."))
    }

    private var actions: some View {
        VStack(alignment: .leading, spacing: 22) {
            if let failure = model.loginError {
                Text(verbatim: failure).font(.subheadline).foregroundStyle(BellChrome.accent)
                    .fixedSize(horizontal: false, vertical: true)
            }
            Button(action: submit) {
                HStack(spacing: 8) {
                    if !model.isSigningIn && selected == .plex { Image(systemName: "safari") }
                    shellText(model.isSigningIn ? "Connecting…" : selected == .plex ? "Sign in with Plex" : "Connect to library")
                        .font(.headline)
                }.frame(maxWidth: .infinity, minHeight: 44)
            }
            .buttonStyle(.borderedProminent).buttonBorderShape(.capsule)
            .disabled(!canSubmit)
            if service == .plex && server.isEmpty && !model.isSigningIn {
                Button(shellString("Plex Servers")) { beginSignIn(chosen: .plex) }
                    .disabled(loginAttempt != nil)
            }
            if model.isSigningIn && selected == .plex {
                Button(shellString("Cancel"), role: .cancel, action: cancelSignIn)
            }
        }
    }

    private var plexChoices: some View {
        formGroup("Plex Servers") {
            ForEach(choices) { choice in
                Button {
                    task = Task { await model.selectPlexServer(choice) }
                } label: { optionRow(choice.server, detail: nil, symbol: "server.rack") }
            }
        } footer: { EmptyView() }
    }
    private var savedAccounts: some View {
        formGroup("Server") {
            ForEach(saved) { choice in
                Button { task = Task { await model.useSavedAccount(choice) } } label: {
                    optionRow(choice.server, detail: nil, symbol: "server.rack")
                }
            }
        } footer: { EmptyView() }
    }
    private func formGroup<Fields: View, Footer: View>(
        _ title: LocalizedStringKey, @ViewBuilder fields: () -> Fields, @ViewBuilder footer: () -> Footer
    ) -> some View {
        VStack(alignment: .leading, spacing: 7) {
            shellText(title).font(.footnote.weight(.semibold)).foregroundStyle(.secondary).padding(.leading, 12)
            VStack(alignment: .leading, spacing: 6, content: fields)
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, 16).padding(.vertical, 10)
                .background(Color(uiColor: .secondarySystemGroupedBackground), in: .rect(cornerRadius: 26))
                .disabled(model.isSigningIn)
            footer().font(.footnote).foregroundStyle(.secondary).padding(.horizontal, 12)
        }
    }
    private func optionRow(_ title: String, detail: String?, symbol: String) -> some View {
        HStack(spacing: 12) {
            Image(systemName: symbol).font(.title3).foregroundStyle(BellChrome.accent)
            VStack(alignment: .leading) {
                Text(verbatim: title).font(.body)
                if let detail { Text(verbatim: detail).font(.footnote).foregroundStyle(.secondary) }
            }
            Spacer()
            Image(systemName: "chevron.forward").font(.caption.weight(.semibold)).foregroundStyle(.tertiary)
        }.contentShape(Rectangle()).frame(minHeight: 44).foregroundStyle(.primary)
    }

    private var canSubmit: Bool {
        guard !model.isSigningIn, loginAttempt == nil else { return false }
        guard let selected, !server.isEmpty else { return false }
        return selected == .plex || !username.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
    }

    private func cancelSignIn() {
        loginAttempt = nil
        task?.cancel()
    }

    private func submit() {
        guard canSubmit, let selected else { return }
        beginSignIn(chosen: selected)
    }

    private func beginSignIn(chosen: ServerKind) {
        guard !model.isSigningIn, loginAttempt == nil else { return }
        field = nil
        let target = address, name = username
        let entered = chosen == .plex ? "" : password
        password.removeAll()
        choices = []
        let nonce = UUID()
        loginAttempt = nonce
        task = Task { @MainActor in
            let found = await model.signIn(address: target, username: name, password: entered,
                                           service: chosen, onPlexDetected: {
                guard loginAttempt == nonce else { return }
                service = .plex
            }, openPlex: { url in
                guard loginAttempt == nonce else { return }
                openURL(url)
            })
            guard loginAttempt == nonce, !Task.isCancelled else { return }
            loginAttempt = nil
            choices = found
        }
    }
}
