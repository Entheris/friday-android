import AuthenticationServices
import Foundation
import UIKit
import FridayCore

@MainActor
final class SpotifyAuthSession: NSObject, ASWebAuthenticationPresentationContextProviding {
    private var activeSession: ASWebAuthenticationSession?

    func authorize(clientId: String) async throws -> (code: String, verifier: String) {
        let verifier = SpotifyConnectClient.generateCodeVerifier()
        guard let authURL = SpotifyConnectClient.buildAuthorizeURL(clientId: clientId, codeVerifier: verifier) else {
            throw NSError(domain: "SpotifyAuth", code: 400, userInfo: [NSLocalizedDescriptionKey: "Invalid Spotify Client ID."])
        }

        return try await withCheckedThrowingContinuation { cont in
            let session = ASWebAuthenticationSession(url: authURL, callbackURLScheme: "friday") { [weak self] callbackURL, error in
                Task { @MainActor in
                    self?.activeSession = nil
                }
                if let error {
                    cont.resume(throwing: error)
                    return
                }
                guard let callbackURL,
                      let comps = URLComponents(url: callbackURL, resolvingAgainstBaseURL: false),
                      let code = comps.queryItems?.first(where: { $0.name == "code" })?.value,
                      !code.isEmpty else {
                    let errMsg = callbackURL.flatMap {
                        URLComponents(url: $0, resolvingAgainstBaseURL: false)?.queryItems?.first(where: { $0.name == "error" })?.value
                    } ?? "Spotify authorization cancelled."
                    cont.resume(throwing: NSError(domain: "SpotifyAuth", code: 401, userInfo: [NSLocalizedDescriptionKey: errMsg]))
                    return
                }
                cont.resume(returning: (code, verifier))
            }
            session.presentationContextProvider = self
            session.prefersEphemeralWebBrowserSession = false
            self.activeSession = session
            session.start()
        }
    }

    func presentationAnchor(for session: ASWebAuthenticationSession) -> ASPresentationAnchor {
        UIApplication.shared.connectedScenes
            .compactMap { $0 as? UIWindowScene }
            .flatMap { $0.windows }
            .first(where: { $0.isKeyWindow }) ?? ASPresentationAnchor()
    }
}
