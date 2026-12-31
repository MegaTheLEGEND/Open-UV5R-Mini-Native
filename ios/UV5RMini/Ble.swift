import CoreBluetooth
import Foundation

/// The one link to a radio. Everything runs on the main thread, one GATT operation at a time, so they queue
/// (as Ble.java does on Android).
final class Ble: NSObject, CBCentralManagerDelegate, CBPeripheralDelegate {
    typealias Done = (String?) -> Void

    var onValue: ((_ device: String, _ service: CBUUID, _ chr: CBUUID, _ data: Data) -> Void)?
    var onGone: ((_ device: String) -> Void)?
    var onDiscover: ((CBPeripheral, [String: Any], NSNumber) -> Void)?

    private struct Job {
        let start: () -> Bool
        let done: Done
    }

    private var central: CBCentralManager?
    private var whenKnown: [(Bool) -> Void] = []
    private var found: [UUID: CBPeripheral] = [:]
    private var queue: [Job] = []
    private var running: Job?
    private var timer: Timer?
    private var peripheral: CBPeripheral?
    private var ready = false
    private var undiscovered = 0
    private var chunks: [Data] = []      // a write without response still being sent
    private var writing: CBCharacteristic?

    // MARK: - Power and permission

    /// The first use makes iOS ask for Bluetooth. then(false): off, or not allowed.
    func whenReady(_ then: @escaping (Bool) -> Void) {
        if central == nil { central = CBCentralManager(delegate: self, queue: .main) }
        switch central!.state {
        case .poweredOn: then(true)
        case .unknown, .resetting: whenKnown.append(then)
        default: then(false)
        }
    }

    func centralManagerDidUpdateState(_ central: CBCentralManager) {
        if central.state == .unknown || central.state == .resetting { return }
        let on = central.state == .poweredOn
        let waiting = whenKnown
        whenKnown = []
        waiting.forEach { $0(on) }
        if !on && peripheral != nil { drop("Bluetooth is off") }
    }

    // MARK: - Scanning

    func startScan() {
        central?.scanForPeripherals(withServices: nil, options: [CBCentralManagerScanOptionAllowDuplicatesKey: false])
    }

    func stopScan() {
        if central?.state == .poweredOn { central?.stopScan() }
    }

    func centralManager(_ central: CBCentralManager, didDiscover p: CBPeripheral,
                        advertisementData: [String: Any], rssi: NSNumber) {
        found[p.identifier] = p
        onDiscover?(p, advertisementData, rssi)
    }

    // MARK: - The queue

    private func add(_ start: @escaping () -> Bool, _ done: @escaping Done) {
        queue.append(Job(start: start, done: done))
        next()
    }

    private func next() {
        if running != nil || queue.isEmpty { return }
        let job = queue.removeFirst()
        running = job
        timer = Timer.scheduledTimer(withTimeInterval: 15, repeats: false) { [weak self] _ in
            self?.drop("the radio did not answer")
        }
        if !job.start() { finish("Bluetooth refused") }
    }

    private func finish(_ error: String?) {
        guard let job = running else { return }
        running = nil
        timer?.invalidate()
        job.done(error)
        next()
    }

    // MARK: - What the page asks for

    func connect(_ address: String, done: @escaping Done) {
        whenReady { [weak self] on in
            guard let self else { return }
            guard on else { return done("Bluetooth is off or not allowed") }
            self.add({ [weak self] in
                guard let self, let central = self.central, let id = UUID(uuidString: address) else { return false }
                if self.ready && self.peripheral?.identifier == id {
                    DispatchQueue.main.async { self.finish(nil) }
                    return true
                }
                self.close()
                guard let p = self.found[id] ?? central.retrievePeripherals(withIdentifiers: [id]).first else { return false }
                self.peripheral = p
                p.delegate = self
                central.connect(p)
                return true
            }, done)
        }
    }

    private func characteristic(_ service: CBUUID, _ chr: CBUUID?) -> CBCharacteristic? {
        guard ready, let chr else { return nil }
        return peripheral?.services?.first { $0.uuid == service }?.characteristics?.first { $0.uuid == chr }
    }

    /// Is the service (and the characteristic, unless nil) there?
    func has(_ service: CBUUID, _ chr: CBUUID?) -> Bool {
        guard ready, peripheral?.services?.contains(where: { $0.uuid == service }) == true else { return false }
        return chr == nil || characteristic(service, chr) != nil
    }

    func notify(_ service: CBUUID, _ chr: CBUUID, done: @escaping Done) {
        add({ [weak self] in
            guard let self, let c = self.characteristic(service, chr) else { return false }
            self.peripheral?.setNotifyValue(true, for: c)
            return true
        }, done)
    }

    func write(_ service: CBUUID, _ chr: CBUUID, _ data: Data, response: Bool, done: @escaping Done) {
        add({ [weak self] in
            guard let self, let p = self.peripheral, let c = self.characteristic(service, chr) else { return false }
            if response {
                p.writeValue(data, for: c, type: .withResponse)
                return true
            }
            let size = max(1, p.maximumWriteValueLength(for: .withoutResponse))
            self.chunks = stride(from: 0, to: data.count, by: size).map {
                data.subdata(in: $0 ..< min($0 + size, data.count))
            }
            self.writing = c
            DispatchQueue.main.async { self.pump() }
            return true
        }, done)
    }

    // iOS drops writes without response that come faster than the link takes them
    private func pump() {
        guard let p = peripheral, let c = writing else { return }
        while !chunks.isEmpty && p.canSendWriteWithoutResponse {
            p.writeValue(chunks.removeFirst(), for: c, type: .withoutResponse)
        }
        if chunks.isEmpty {
            writing = nil
            finish(nil)
        }
    }

    func peripheralIsReady(toSendWriteWithoutResponse p: CBPeripheral) {
        if p === peripheral { pump() }
    }

    /// Closes the link. The page is not told: the caller asked for this.
    private func close() {
        ready = false
        chunks = []
        writing = nil
        if let p = peripheral {
            peripheral = nil
            if central?.state == .poweredOn { central?.cancelPeripheralConnection(p) }
        }
    }

    private func fail(_ error: String) {
        timer?.invalidate()
        let waiting = (running.map { [$0] } ?? []) + queue
        running = nil
        queue = []
        waiting.forEach { $0.done(error) }
    }

    func disconnect() {
        close()
        fail("disconnected")
    }

    private func drop(_ error: String) {
        let address = ready ? peripheral?.identifier.uuidString : nil
        close()
        fail(error)
        if let address { onGone?(address) }
    }

    // MARK: - Callbacks. One from a link already closed is ignored.

    func centralManager(_ central: CBCentralManager, didConnect p: CBPeripheral) {
        if p === peripheral { p.discoverServices(nil) }
    }

    func centralManager(_ central: CBCentralManager, didFailToConnect p: CBPeripheral, error: Error?) {
        if p === peripheral { drop(error?.localizedDescription ?? "could not connect") }
    }

    func centralManager(_ central: CBCentralManager, didDisconnectPeripheral p: CBPeripheral, error: Error?) {
        if p === peripheral { drop(error?.localizedDescription ?? "the link closed") }
    }

    func peripheral(_ p: CBPeripheral, didDiscoverServices error: Error?) {
        guard p === peripheral else { return }
        let services = p.services ?? []
        if error != nil || services.isEmpty { return drop("no services") }
        undiscovered = services.count
        services.forEach { p.discoverCharacteristics(nil, for: $0) }
    }

    func peripheral(_ p: CBPeripheral, didDiscoverCharacteristicsFor service: CBService, error: Error?) {
        guard p === peripheral, !ready else { return }
        undiscovered -= 1
        if undiscovered == 0 {
            ready = true
            finish(nil)
        }
    }

    func peripheral(_ p: CBPeripheral, didUpdateNotificationStateFor c: CBCharacteristic, error: Error?) {
        if p === peripheral { finish(error.map { "notify failed (\($0.localizedDescription))" }) }
    }

    func peripheral(_ p: CBPeripheral, didWriteValueFor c: CBCharacteristic, error: Error?) {
        if p === peripheral { finish(error.map { "write failed (\($0.localizedDescription))" }) }
    }

    func peripheral(_ p: CBPeripheral, didUpdateValueFor c: CBCharacteristic, error: Error?) {
        guard p === peripheral, error == nil, let value = c.value, let service = c.service else { return }
        onValue?(p.identifier.uuidString, service.uuid, c.uuid, value)
    }
}
