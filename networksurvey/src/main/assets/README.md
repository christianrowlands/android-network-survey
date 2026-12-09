The company identifiers provided in the company_identifiers.yaml are pulled from: https://bitbucket.org/bluetooth-SIG/public/src/main/assigned_numbers/uuids/service_class.yaml

To download the latest version of that file and package it with this app, run the following command:

```bash
./gradlew downloadBluetoothCompanyIdentifiers
```

The same is true for the member_uuids.yaml file, which is pulled from: https://bitbucket.org/bluetooth-SIG/public/src/main/assigned_numbers/uuids/service_class.yaml

To download the latest version of that file and package it with this app, run the following command:

```bash
./gradlew downloadBluetoothMemberUuid
```

The suggested 5G gNB ID lengths in gnb_id_lengths.json come from the tower service (network-survey-tower-service). There, `make refresh-gnb` infers each network's length from public tower data and lists the proposals, a person approves them in `gnb/data/pins.csv`, and `make gnb-table` writes `gnb/data/gnb_id_lengths.json` from the approved rows only and copies it here when this repo is checked out next to the tower service. Do not edit the copy here by hand.
