import CoreBluetooth
import UIKit

/// The list of radios in range, as a browser shows for requestDevice().
final class Chooser: UITableViewController, UIAdaptivePresentationControllerDelegate {
    private struct Row {
        let id: UUID
        let name: String
        let rssi: Int
        let offered: Bool
    }

    private let ble: Ble
    private let services: [CBUUID]
    private var picked: ((_ id: String?, _ name: String) -> Void)?   // nil id: cancelled
    private var seen: [Row] = []
    private var all: Bool
    private var rows: [Row] { all ? seen : seen.filter(\.offered) }

    init(ble: Ble, services: [CBUUID], picked: @escaping (String?, String) -> Void) {
        self.ble = ble
        self.services = services
        self.picked = picked
        all = services.isEmpty
        super.init(style: .insetGrouped)
    }

    required init?(coder: NSCoder) { fatalError("not used") }

    override func viewDidLoad() {
        super.viewDidLoad()
        title = "Looking for radios"
        navigationItem.leftBarButtonItem = UIBarButtonItem(systemItem: .cancel, primaryAction: UIAction { [weak self] _ in
            self?.answer(nil, "")
        })
        if !all {
            navigationItem.rightBarButtonItem = UIBarButtonItem(title: "Show all", primaryAction: UIAction { [weak self] _ in
                self?.all = true
                self?.navigationItem.rightBarButtonItem = nil
                self?.tableView.reloadData()
            })
        }
        ble.onDiscover = { [weak self] p, ad, rssi in
            guard let self, !self.seen.contains(where: { $0.id == p.identifier }) else { return }
            let name = ad[CBAdvertisementDataLocalNameKey] as? String ?? p.name ?? "(no name)"
            let has = ad[CBAdvertisementDataServiceUUIDsKey] as? [CBUUID] ?? []
            self.seen.append(Row(id: p.identifier, name: name, rssi: rssi.intValue,
                                 offered: has.contains(where: self.services.contains)))
            self.tableView.reloadData()
        }
        ble.startScan()
    }

    private func answer(_ id: String?, _ name: String) {
        guard let picked else { return }
        self.picked = nil
        ble.stopScan()
        ble.onDiscover = nil
        dismiss(animated: true) { picked(id, name) }
    }

    func presentationControllerDidDismiss(_ presentationController: UIPresentationController) {
        picked?(nil, "")
        picked = nil
        ble.stopScan()
        ble.onDiscover = nil
    }

    override func tableView(_ tableView: UITableView, numberOfRowsInSection section: Int) -> Int { rows.count }

    override func tableView(_ tableView: UITableView, cellForRowAt indexPath: IndexPath) -> UITableViewCell {
        let cell = UITableViewCell(style: .subtitle, reuseIdentifier: nil)
        let row = rows[indexPath.row]
        var content = cell.defaultContentConfiguration()
        content.text = row.name
        content.secondaryText = "\(row.id.uuidString.prefix(8)) · \(row.rssi) dBm"
        cell.contentConfiguration = content
        return cell
    }

    override func tableView(_ tableView: UITableView, didSelectRowAt indexPath: IndexPath) {
        let row = rows[indexPath.row]
        answer(row.id.uuidString, row.name)
    }
}
