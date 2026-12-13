import CoreLocation
import Foundation

/// Battery-friendly single-shot city-level CoreLocation helper for FRIDAY iOS.
/// - Requests When-In-Use permission politely once; if denied, never nags and returns nil cleanly.
/// - Uses kCLLocationAccuracyKilometer + 7s timeout (zero continuous GPS tracking).
@MainActor
final class LocationWeatherManager: NSObject, ObservableObject {
    @Published private(set) var authorizationStatus: CLAuthorizationStatus
    var onAuthorizationGranted: (() -> Void)?

    private let manager = CLLocationManager()
    private let geocoder = CLGeocoder()
    private var pendingContinuation: CheckedContinuation<CLLocation?, Never>?
    private var timeoutTask: Task<Void, Never>?
    private var cachedFix: (date: Date, lat: Double, lon: Double, label: String)?

    var isAuthorized: Bool {
        authorizationStatus == .authorizedWhenInUse || authorizationStatus == .authorizedAlways
    }

    var statusLabel: String {
        switch authorizationStatus {
        case .authorizedWhenInUse, .authorizedAlways:
            return "Active · Using your current city"
        case .denied, .restricted:
            return "Permission denied · Using default city"
        case .notDetermined:
            return "Ask on launch · Falls back to default city"
        @unknown default:
            return "Using default city"
        }
    }

    override init() {
        self.authorizationStatus = manager.authorizationStatus
        super.init()
        manager.delegate = self
        manager.desiredAccuracy = kCLLocationAccuracyKilometer
    }

    func requestPermissionIfNeeded() {
        authorizationStatus = manager.authorizationStatus
        if authorizationStatus == .notDetermined {
            manager.requestWhenInUseAuthorization()
        }
    }

    func fetchCoarseLocation(
        reverseGeocodeFallback: @escaping (Double, Double) async -> String?
    ) async -> (lat: Double, lon: Double, label: String)? {
        authorizationStatus = manager.authorizationStatus
        guard isAuthorized else { return nil }

        if let cached = cachedFix, Date().timeIntervalSince(cached.date) < 1200 {
            return (cached.lat, cached.lon, cached.label)
        }

        let location: CLLocation?
        if let last = manager.location, abs(last.timestamp.timeIntervalSinceNow) < 1200 {
            location = last
        } else {
            location = await requestSingleLocationFix()
        }
        guard let loc = location else { return nil }

        let lat = loc.coordinate.latitude
        let lon = loc.coordinate.longitude
        let appleLabel = await reverseGeocodeApple(location: loc)
        var fallbackLabel: String? = nil
        if appleLabel == nil {
            fallbackLabel = await reverseGeocodeFallback(lat, lon)
        }
        let label = appleLabel ?? fallbackLabel ?? "Current Location"
        cachedFix = (Date(), lat, lon, label)
        return (lat, lon, label)
    }

    private func requestSingleLocationFix() async -> CLLocation? {
        if let existing = pendingContinuation {
            pendingContinuation = nil
            existing.resume(returning: nil)
        }
        timeoutTask?.cancel()

        return await withCheckedContinuation { cont in
            self.pendingContinuation = cont
            self.manager.requestLocation()
            self.timeoutTask = Task { [weak self] in
                try? await Task.sleep(nanoseconds: 7_000_000_000)
                guard !Task.isCancelled else { return }
                self?.resolvePending(with: self?.manager.location)
            }
        }
    }

    private func resolvePending(with location: CLLocation?) {
        timeoutTask?.cancel()
        timeoutTask = nil
        if let cont = pendingContinuation {
            pendingContinuation = nil
            cont.resume(returning: location)
        }
    }

    private func reverseGeocodeApple(location: CLLocation) async -> String? {
        do {
            let placemarks = try await geocoder.reverseGeocodeLocation(location)
            guard let place = placemarks.first else { return nil }
            let city = place.locality ?? place.subAdministrativeArea ?? place.administrativeArea
            guard let city, !city.isEmpty else { return nil }
            let parts = [
                city,
                (place.administrativeArea != nil && place.administrativeArea != city) ? place.administrativeArea : nil,
                place.country,
            ].compactMap { $0 }.filter { !$0.isEmpty }
            return parts.joined(separator: ", ")
        } catch {
            return nil
        }
    }
}

extension LocationWeatherManager: CLLocationManagerDelegate {
    nonisolated func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        let newStatus = manager.authorizationStatus
        Task { @MainActor [weak self] in
            guard let self else { return }
            let wasAuthorized = self.isAuthorized
            self.authorizationStatus = newStatus
            if !wasAuthorized && self.isAuthorized {
                self.onAuthorizationGranted?()
            }
        }
    }

    nonisolated func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        let best = locations.last
        Task { @MainActor [weak self] in
            self?.resolvePending(with: best)
        }
    }

    nonisolated func locationManager(_ manager: CLLocationManager, didFailWithError error: Error) {
        Task { @MainActor [weak self] in
            self?.resolvePending(with: nil)
        }
    }
}
