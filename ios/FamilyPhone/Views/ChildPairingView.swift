import AVFoundation
import SwiftUI

public struct ChildPairingView: View {
    @ObservedObject var childStore: ChildModeStore
    public let onBackToRoleSelection: () -> Void

    @State private var manualCode: String = ""
    @State private var showScanner: Bool = false
    @State private var showManualEntry: Bool = false

    public init(childStore: ChildModeStore, onBackToRoleSelection: @escaping () -> Void) {
        self.childStore = childStore
        self.onBackToRoleSelection = onBackToRoleSelection
    }

    public var body: some View {
        ZStack {
            FamilyTheme.background
                .ignoresSafeArea()

            ScrollView {
                VStack(spacing: 20) {
                    headerCard

                    if let banner = childStore.banner, !banner.isEmpty {
                        HStack(alignment: .top, spacing: 10) {
                            Image(systemName: "info.circle.fill")
                                .foregroundColor(FamilyTheme.warnFg)
                            Text(banner)
                                .font(.footnote.weight(.medium))
                                .foregroundColor(FamilyTheme.warnFg)
                                .frame(maxWidth: .infinity, alignment: .leading)
                            Button {
                                childStore.banner = nil
                            } label: {
                                Image(systemName: "xmark")
                                    .font(.caption.weight(.bold))
                                    .foregroundColor(FamilyTheme.warnFg)
                            }
                        }
                        .padding(14)
                        .background(FamilyTheme.warnBg)
                        .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
                    }

                    if childStore.deviceId != nil && !childStore.confirmed {
                        confirmationCard
                    } else {
                        pairOptionsCard
                    }

                    Button {
                        if childStore.deviceId != nil && !childStore.confirmed {
                            childStore.unpairAndExitChildMode()
                        } else {
                            onBackToRoleSelection()
                        }
                    } label: {
                        Text(childStore.deviceId != nil && !childStore.confirmed ? "Cancel Pairing" : "Back to Role Selection")
                            .font(.subheadline.weight(.semibold))
                            .foregroundColor(FamilyTheme.muted)
                    }
                    .padding(.top, 4)
                }
                .padding(.horizontal, 18)
                .padding(.vertical, 28)
                .frame(maxWidth: 460)
            }
            .scrollDismissesKeyboard(.interactively)
        }
        .sheet(isPresented: $showScanner) {
            QRScannerSheet { payload in
                showScanner = false
                Task { _ = await childStore.enroll(from: payload) }
            } onCancel: {
                showScanner = false
            }
        }
    }

    private var headerCard: some View {
        VStack(spacing: 8) {
            ZStack {
                RoundedRectangle(cornerRadius: 18, style: .continuous)
                    .fill(Color.white.opacity(0.14))
                    .frame(width: 60, height: 60)
                Image(systemName: "qrcode.viewfinder")
                    .font(.system(size: 30, weight: .semibold))
                    .foregroundColor(.white)
            }
            Text("Pair Child's iPhone")
                .font(.title2.weight(.bold))
                .foregroundColor(.white)
            Text("Connect this iPhone to your family household")
                .font(.subheadline)
                .foregroundColor(.white.opacity(0.88))
        }
        .frame(maxWidth: .infinity)
        .padding(.vertical, 26)
        .padding(.horizontal, 20)
        .background(FamilyTheme.primaryFill)
        .clipShape(RoundedRectangle(cornerRadius: 24, style: .continuous))
    }

    private var pairOptionsCard: some View {
        VStack(alignment: .leading, spacing: 16) {
            Text("On your parent's phone or browser, open your child's profile, tap Phone → Pair Phone, then scan the QR code.")
                .font(.subheadline)
                .foregroundColor(FamilyTheme.muted)

            Button {
                showScanner = true
            } label: {
                HStack(spacing: 8) {
                    Image(systemName: "camera.fill")
                    Text("Scan Pairing QR Code")
                        .font(.body.weight(.semibold))
                }
                .frame(maxWidth: .infinity)
                .padding(.vertical, 14)
                .background(FamilyTheme.primaryFill)
                .foregroundColor(.white)
                .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
            }
            .disabled(childStore.busy)

            DisclosureGroup("Paste pairing code instead", isExpanded: $showManualEntry) {
                VStack(spacing: 12) {
                    TextField("Paste QR text or pairing ticket", text: $manualCode, axis: .vertical)
                        .lineLimit(2...4)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                        .font(.subheadline.monospaced())
                        .foregroundColor(FamilyTheme.ink)
                        .padding(12)
                        .background(FamilyTheme.fieldBg)
                        .overlay(
                            RoundedRectangle(cornerRadius: 12, style: .continuous)
                                .stroke(FamilyTheme.border, lineWidth: 1)
                        )
                        .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))

                    Button {
                        let raw = manualCode
                        Task { _ = await childStore.enroll(from: raw) }
                    } label: {
                        HStack(spacing: 8) {
                            if childStore.busy { ProgressView().tint(.white).controlSize(.small) }
                            Text("Pair with Code")
                                .font(.subheadline.weight(.semibold))
                        }
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 12)
                        .background(manualCode.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? FamilyTheme.primaryFill.opacity(0.45) : FamilyTheme.primaryFill)
                        .foregroundColor(.white)
                        .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                    }
                    .disabled(manualCode.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || childStore.busy)
                }
                .padding(.top, 10)
            }
            .font(.subheadline.weight(.semibold))
            .tint(FamilyTheme.primary)
        }
        .padding(20)
        .background(FamilyTheme.surface)
        .overlay(
            RoundedRectangle(cornerRadius: 20, style: .continuous)
                .stroke(FamilyTheme.border, lineWidth: 1)
        )
        .clipShape(RoundedRectangle(cornerRadius: 20, style: .continuous))
    }

    private var confirmationCard: some View {
        VStack(spacing: 16) {
            Text("Enter this code on the parent app")
                .font(.headline)
                .foregroundColor(FamilyTheme.ink)

            if let code = childStore.confirmationCode, !code.isEmpty {
                let spaced = Self.formatConfirmation(code)
                Text(spaced)
                    .font(.system(size: 34, weight: .bold, design: .monospaced))
                    .foregroundColor(FamilyTheme.primary)
                    .padding(.vertical, 14)
                    .padding(.horizontal, 20)
                    .background(FamilyTheme.primarySoft)
                    .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
            } else {
                ProgressView("Requesting confirmation code…")
                    .tint(FamilyTheme.primary)
            }

            HStack(spacing: 8) {
                ProgressView()
                    .controlSize(.small)
                    .tint(FamilyTheme.primary)
                Text("Waiting for parent confirmation…")
                    .font(.caption)
                    .foregroundColor(FamilyTheme.muted)
            }

            Button {
                Task { await childStore.renewConfirmation() }
            } label: {
                Text("Generate New Code")
                    .font(.subheadline.weight(.semibold))
                    .padding(.horizontal, 16)
                    .padding(.vertical, 9)
                    .background(FamilyTheme.fieldBg)
                    .foregroundColor(FamilyTheme.ink)
                    .overlay(
                        RoundedRectangle(cornerRadius: 12, style: .continuous)
                            .stroke(FamilyTheme.border, lineWidth: 1)
                    )
                    .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
            }
            .disabled(childStore.busy)
        }
        .frame(maxWidth: .infinity)
        .padding(22)
        .background(FamilyTheme.surface)
        .overlay(
            RoundedRectangle(cornerRadius: 20, style: .continuous)
                .stroke(FamilyTheme.primary.opacity(0.4), lineWidth: 1.5)
        )
        .clipShape(RoundedRectangle(cornerRadius: 20, style: .continuous))
    }

    private static func formatConfirmation(_ raw: String) -> String {
        let digits = raw.filter(\.isNumber)
        if digits.count == 8 {
            return "\(digits.prefix(4)) \(digits.suffix(4))"
        }
        return raw
    }
}

// MARK: - AVFoundation QR Scanner Sheet

private struct QRScannerSheet: View {
    let onScan: (String) -> Void
    let onCancel: () -> Void
    @State private var cameraDenied: Bool = false

    var body: some View {
        NavigationStack {
            ZStack {
                if cameraDenied {
                    VStack(spacing: 12) {
                        Image(systemName: "camera.fill")
                            .font(.largeTitle)
                            .foregroundColor(FamilyTheme.muted)
                        Text("Camera access is off")
                            .font(.headline)
                            .foregroundColor(FamilyTheme.ink)
                        Text("Enable Camera in iOS Settings to scan the pairing QR code, or close and paste the code instead.")
                            .font(.subheadline)
                            .foregroundColor(FamilyTheme.muted)
                            .multilineTextAlignment(.center)
                            .padding(.horizontal, 28)
                    }
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .background(FamilyTheme.background)
                } else {
                    QRScannerRepresentable(onScan: onScan, onDenied: { cameraDenied = true })
                        .ignoresSafeArea()
                    RoundedRectangle(cornerRadius: 24, style: .continuous)
                        .stroke(Color.white.opacity(0.85), lineWidth: 3)
                        .frame(width: 240, height: 240)
                }
            }
            .navigationTitle("Scan QR Code")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel", action: onCancel)
                }
            }
        }
    }
}

private struct QRScannerRepresentable: UIViewControllerRepresentable {
    let onScan: (String) -> Void
    let onDenied: () -> Void

    func makeUIViewController(context: Context) -> ScannerViewController {
        let vc = ScannerViewController()
        vc.onScan = onScan
        vc.onDenied = onDenied
        return vc
    }

    func updateUIViewController(_ uiViewController: ScannerViewController, context: Context) {}

    final class ScannerViewController: UIViewController, AVCaptureMetadataOutputObjectsDelegate {
        var onScan: ((String) -> Void)?
        var onDenied: (() -> Void)?

        private let session = AVCaptureSession()
        private var previewLayer: AVCaptureVideoPreviewLayer?
        private var didEmit = false

        override func viewDidLoad() {
            super.viewDidLoad()
            view.backgroundColor = .black

            switch AVCaptureDevice.authorizationStatus(for: .video) {
            case .authorized:
                configureSession()
            case .notDetermined:
                AVCaptureDevice.requestAccess(for: .video) { [weak self] granted in
                    DispatchQueue.main.async {
                        if granted {
                            self?.configureSession()
                        } else {
                            self?.onDenied?()
                        }
                    }
                }
            default:
                DispatchQueue.main.async { [weak self] in self?.onDenied?() }
            }
        }

        override func viewDidLayoutSubviews() {
            super.viewDidLayoutSubviews()
            previewLayer?.frame = view.bounds
        }

        override func viewWillDisappear(_ animated: Bool) {
            super.viewWillDisappear(animated)
            if session.isRunning {
                DispatchQueue.global(qos: .userInitiated).async { [session] in
                    session.stopRunning()
                }
            }
        }

        private func configureSession() {
            guard let device = AVCaptureDevice.default(for: .video),
                  let input = try? AVCaptureDeviceInput(device: device),
                  session.canAddInput(input) else {
                onDenied?()
                return
            }
            session.addInput(input)
            let output = AVCaptureMetadataOutput()
            guard session.canAddOutput(output) else {
                onDenied?()
                return
            }
            session.addOutput(output)
            output.setMetadataObjectsDelegate(self, queue: .main)
            output.metadataObjectTypes = [.qr]

            let layer = AVCaptureVideoPreviewLayer(session: session)
            layer.videoGravity = .resizeAspectFill
            layer.frame = view.bounds
            view.layer.addSublayer(layer)
            previewLayer = layer

            DispatchQueue.global(qos: .userInitiated).async { [session] in
                session.startRunning()
            }
        }

        func metadataOutput(
            _ output: AVCaptureMetadataOutput,
            didOutput metadataObjects: [AVMetadataObject],
            from connection: AVCaptureConnection
        ) {
            guard !didEmit,
                  let obj = metadataObjects.first as? AVMetadataMachineReadableCodeObject,
                  let value = obj.stringValue,
                  !value.isEmpty else { return }
            didEmit = true
            session.stopRunning()
            onScan?(value)
        }
    }
}
