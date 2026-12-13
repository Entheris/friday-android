import SwiftUI

@main
struct FridayIOSApp: App {
    @StateObject private var viewModel = FridayViewModel()
    @State private var showBriefing = false
    @State private var showSettings = false

    var body: some Scene {
        WindowGroup {
            HudView(
                vm: viewModel,
                voice: viewModel.voice,
                showBriefing: $showBriefing,
                showSettings: $showSettings
            )
            .preferredColorScheme(.dark)
            .sheet(isPresented: $showBriefing) {
                BriefingSheetView(vm: viewModel)
            }
            .sheet(isPresented: $showSettings) {
                ControlCenterSheetView(vm: viewModel, voice: viewModel.voice, location: viewModel.location)
            }
        }
    }
}
