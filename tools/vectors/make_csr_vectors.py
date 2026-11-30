#!/usr/bin/env python3
"""Writes PKCS#10 certificate request test vectors made by the cryptography package, with the keys that signed them."""
import base64
import json
import pathlib

from cryptography import x509
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import rsa
from cryptography.x509.oid import NameOID

OUT = pathlib.Path(__file__).resolve().parents[2] / "core/src/test/resources/vectors/csr.json"
NAMES = {"CN": NameOID.COMMON_NAME, "O": NameOID.ORGANIZATION_NAME, "OU": NameOID.ORGANIZATIONAL_UNIT_NAME,
         "L": NameOID.LOCALITY_NAME, "ST": NameOID.STATE_OR_PROVINCE_NAME, "C": NameOID.COUNTRY_NAME,
         "EMAILADDRESS": NameOID.EMAIL_ADDRESS, "DC": NameOID.DOMAIN_COMPONENT}
SUBJECTS = [
    [["CN", "alice"]],
    [["CN", "alice"], ["O", "TAK"], ["OU", "TAK"]],
    [["CN", "bravo-2"], ["O", "Example Org"], ["OU", "Blue Team"], ["L", "Olympia"], ["ST", "WA"], ["C", "US"]],
    [["CN", "émile"], ["EMAILADDRESS", "e@example.com"], ["DC", "example"]],
    [["CN", "x" * 200], ["OU", "long names use two length bytes"]],
]
SIZES = [2048, 2048, 3072, 2048, 2048]

cases = []
for subject, bits in zip(SUBJECTS, SIZES):
    key = rsa.generate_private_key(public_exponent=65537, key_size=bits)
    name = x509.Name([x509.RelativeDistinguishedName([x509.NameAttribute(NAMES[n], v)]) for n, v in subject])
    csr = x509.CertificateSigningRequestBuilder().subject_name(name).sign(key, hashes.SHA256())
    cases.append({
        "subject": subject,
        "privateKey": base64.b64encode(key.private_bytes(serialization.Encoding.DER, serialization.PrivateFormat.PKCS8,
                                                         serialization.NoEncryption())).decode(),
        "publicKey": base64.b64encode(key.public_key().public_bytes(serialization.Encoding.DER,
                                                                    serialization.PublicFormat.SubjectPublicKeyInfo)).decode(),
        "csr": base64.b64encode(csr.public_bytes(serialization.Encoding.DER)).decode(),
    })

import cryptography
OUT.write_text(json.dumps({"source": f"cryptography {cryptography.__version__}", "cases": cases}, indent=1) + "\n")
print(f"wrote {len(cases)} cases to {OUT}")
