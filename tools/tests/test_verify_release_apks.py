from contextlib import redirect_stderr, redirect_stdout
import importlib.util
import io
import json
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest import mock
import zipfile

SCRIPT = Path(__file__).resolve().parents[1] / 'verify_release_apks.py'
SPEC = importlib.util.spec_from_file_location('verify_release_apks', SCRIPT)
verifier = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(verifier)


class ApkManifestTests(unittest.TestCase):
    def setUp(self):
        self.plan = dict(channel='trail', version_name='0.1.0-trail.20261129', version_code=202611292)
        self.badging = ("package: name='top.mcxiafeng.badger.trail' versionCode='202611292' "
                        "versionName='0.1.0-trail.20261129' platformBuildVersionName='16'\n"
                        "application: label='Badger' icon='res/icon.png'\n")

    def test_valid_distribution_manifest(self):
        verifier.verify_manifest(self.badging, self.plan)

    def test_renamed_wrong_channel_apk_is_rejected(self):
        with self.assertRaisesRegex(ValueError, 'name'):
            verifier.verify_manifest(self.badging.replace('badger.trail', 'badger.foxfire'), self.plan)

    def test_wrong_embedded_versions_are_rejected(self):
        for old, new in [('202611292', '3'), ('0.1.0-trail.20261129', '0.1.0')]:
            with self.subTest(field=old), self.assertRaisesRegex(ValueError, 'identity mismatch'):
                verifier.verify_manifest(self.badging.replace(old, new), self.plan)

    def test_debuggable_distribution_is_rejected(self):
        with self.assertRaisesRegex(ValueError, 'debuggable'):
            verifier.verify_manifest(self.badging + 'application-debuggable\n', self.plan)

    def test_missing_package_record_is_rejected(self):
        with self.assertRaisesRegex(ValueError, 'identity mismatch'):
            verifier.verify_manifest("application: label='Badger'\n", self.plan)


EXPECTED_CERT = 'ab' * 32
OTHER_CERT = 'cd' * 32


def signer_output(digest=EXPECTED_CERT):
    return f'Verifies\nNumber of signers: 1\nSigner #1 certificate SHA-256 digest: {digest}\n'


class CertificateTests(unittest.TestCase):
    def test_normalizes_colons_whitespace_and_case(self):
        formatted = ' \t' + ': '.join(['AB'] * 32) + '\n'
        self.assertEqual(verifier.normalize_certificate_sha256(formatted), EXPECTED_CERT)
        verifier.verify_signer(signer_output(formatted.strip()), formatted)

    def test_missing_or_malformed_pin_is_rejected(self):
        for pin in [None, '', ' : ', 'ab' * 31, 'ab' * 33, 'xz' * 32, 'ab-' * 32, 123]:
            with self.subTest(pin=pin), self.assertRaises(ValueError):
                verifier.normalize_certificate_sha256(pin)

    def test_rejects_ambiguous_missing_or_malformed_signer_output(self):
        outputs = [
            '',
            'Verifies\nNumber of signers: 1\n',
            signer_output().replace('Number of signers: 1\n', ''),
            signer_output().replace('Number of signers: 1', 'Number of signers: 2'),
            signer_output() + f'Signer #2 certificate SHA-256 digest: {EXPECTED_CERT}\n',
            signer_output() + f'Signer #1 certificate SHA-256 digest: {EXPECTED_CERT}\n',
            signer_output().replace('Signer #1', 'Signer #2'),
            signer_output() + 'Number of signers: 1\n',
            signer_output('not-a-sha256'),
            signer_output(''),
        ]
        for output in outputs:
            with self.subTest(output=output), self.assertRaises(ValueError):
                verifier.verify_signer(output, EXPECTED_CERT)


class ApkVerificationTests(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.apk_dir = self.root / 'apks'
        self.apk_dir.mkdir()
        self.sdk = self.root / 'sdk'
        tools = self.sdk / 'build-tools' / verifier.BUILD_TOOLS
        (tools / 'lib').mkdir(parents=True)
        self.analyzer = tools / ('aapt2.exe' if verifier.os.name == 'nt' else 'aapt2')
        self.analyzer.touch()
        (tools / 'lib' / 'apksigner.jar').touch()
        self.plan = dict(channel='trail', version_name='0.1.0-trail.20261129', version_code=202611292)
        self.apks = {}
        for abi in verifier.ABIS:
            apk = self.apk_dir / f'Badger-{self.plan["version_name"]}-202611292-trail-{abi}.apk'
            self.apks[abi] = apk
            with zipfile.ZipFile(apk, 'w') as archive:
                archive.writestr(f'lib/{abi}/libfixture.so', b'fixture')
        patcher = mock.patch.object(verifier.subprocess, 'run')
        self.run = patcher.start()
        self.addCleanup(patcher.stop)
        self.run.return_value = subprocess.CompletedProcess([], 0, stdout=signer_output(), stderr='')
        patcher = mock.patch.object(verifier.subprocess, 'check_output', return_value=(
            "package: name='top.mcxiafeng.badger.trail' versionCode='202611292' "
            "versionName='0.1.0-trail.20261129'\n"))
        self.badging = patcher.start()
        self.addCleanup(patcher.stop)
        self.logs = io.StringIO()
        redirect = redirect_stdout(self.logs)
        redirect.__enter__()
        self.addCleanup(redirect.__exit__, None, None, None)

    def verify(self, pin=EXPECTED_CERT):
        verifier.verify_apks(self.plan, self.apk_dir, self.sdk, pin)

    def test_checks_all_abis_against_formatted_pin_without_dumping_certificate_output(self):
        self.verify(': '.join(['AB'] * 32))
        self.assertEqual(self.run.call_count, len(verifier.ABIS))
        self.assertEqual(self.badging.call_count, len(verifier.ABIS))
        verified_paths = {Path(call.args[0][-1]) for call in self.run.call_args_list}
        self.assertEqual(verified_paths, set(self.apks.values()))
        for call in self.run.call_args_list:
            self.assertIn('--print-certs', call.args[0])
            self.assertTrue(call.kwargs['check'])
            self.assertTrue(call.kwargs['capture_output'])
        self.assertNotIn(EXPECTED_CERT, self.logs.getvalue())
        self.assertNotIn('Number of signers', self.logs.getvalue())
        self.assertEqual(len(self.logs.getvalue().splitlines()), len(verifier.ABIS))

    def test_valid_signature_from_wrong_key_is_rejected(self):
        self.run.return_value.stdout = signer_output(OTHER_CERT)
        with self.assertRaisesRegex(ValueError, '指纹不一致'):
            self.verify()
        self.badging.assert_not_called()

    def test_different_signer_in_any_abi_is_rejected(self):
        for apk in self.apks.values():
            def signing_result(args, **kwargs):
                digest = OTHER_CERT if Path(args[-1]) == apk else EXPECTED_CERT
                return subprocess.CompletedProcess(args, 0, stdout=signer_output(digest), stderr='')
            self.run.side_effect = signing_result
            with self.subTest(apk=apk.name), self.assertRaisesRegex(ValueError, '指纹不一致'):
                self.verify()

    def test_malformed_or_multiple_signers_are_rejected_even_with_success_exit(self):
        for output in [signer_output('bad'), signer_output().replace('signers: 1', 'signers: 2')]:
            self.run.return_value.stdout = output
            with self.subTest(output=output), self.assertRaises(ValueError):
                self.verify()

    def test_invalid_pin_fails_before_running_tools(self):
        for pin in [None, '', 'bad']:
            with self.subTest(pin=pin), self.assertRaises(ValueError):
                self.verify(pin)
        self.run.assert_not_called()
        self.badging.assert_not_called()

    def test_api_pin_argument_is_required(self):
        with self.assertRaises(TypeError):
            verifier.verify_apks(self.plan, self.apk_dir, self.sdk)
        self.run.assert_not_called()

    def test_signature_failure_does_not_echo_tool_output(self):
        self.run.side_effect = subprocess.CalledProcessError(
            1, ['java'], output='certificate-output-marker', stderr='diagnostic-output-marker')
        with self.assertRaisesRegex(ValueError, '签名验证失败') as failure:
            self.verify()
        self.assertNotIn('output-marker', str(failure.exception))
        self.assertNotIn('output-marker', self.logs.getvalue())

    def test_missing_sdk_tools_have_actionable_error(self):
        self.analyzer.unlink()
        with self.assertRaisesRegex(ValueError, 'build-tools;36.0.0'):
            self.verify()
        self.run.assert_not_called()

    def test_missing_apk_still_fails(self):
        next(iter(self.apks.values())).unlink()
        with self.assertRaisesRegex(ValueError, 'exactly three ABI APKs'):
            self.verify()
        self.run.assert_not_called()

    def test_wrong_native_abi_still_fails(self):
        apk = next(iter(self.apks.values()))
        with zipfile.ZipFile(apk, 'w') as archive:
            archive.writestr('lib/wrong-abi/libfixture.so', b'fixture')
        with self.assertRaisesRegex(ValueError, 'Native ABI mismatch'):
            self.verify()


class CliTests(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.plan = self.root / 'plan.json'
        self.plan.write_text(json.dumps({'channel': 'trail'}), encoding='utf-8')
        self.args = ['--plan', str(self.plan), '--apk-dir', str(self.root / 'apks')]

    def test_cli_requires_pin(self):
        errors = io.StringIO()
        with redirect_stderr(errors), self.assertRaises(SystemExit) as failure:
            verifier.main(self.args)
        self.assertEqual(failure.exception.code, 2)
        self.assertIn('--expected-cert-sha256', errors.getvalue())

    def test_sdk_argument_overrides_environment_and_pin_is_normalized(self):
        sdk = self.root / 'chosen-sdk'
        with mock.patch.dict(verifier.os.environ, {'ANDROID_HOME': 'other-sdk'}), \
                mock.patch.object(verifier, 'verify_apks') as verify:
            verifier.main(self.args + ['--sdk', str(sdk), '--expected-cert-sha256',
                                      ':'.join(['AB'] * 32)])
        verify.assert_called_once_with({'channel': 'trail'}, self.root / 'apks', sdk, EXPECTED_CERT)

    def test_sdk_falls_back_to_android_home(self):
        sdk = self.root / 'sdk'
        with mock.patch.dict(verifier.os.environ, {'ANDROID_HOME': str(sdk)}), \
                mock.patch.object(verifier, 'verify_apks') as verify:
            verifier.main(self.args + ['--expected-cert-sha256', EXPECTED_CERT])
        verify.assert_called_once_with({'channel': 'trail'}, self.root / 'apks', sdk, EXPECTED_CERT)

    def test_missing_sdk_has_clear_guidance_without_traceback(self):
        errors = io.StringIO()
        with mock.patch.dict(verifier.os.environ, {'ANDROID_HOME': ''}), \
                redirect_stderr(errors), self.assertRaises(SystemExit) as failure:
            verifier.main(self.args + ['--expected-cert-sha256', EXPECTED_CERT])
        self.assertEqual(failure.exception.code, 2)
        for text in ['--sdk', 'ANDROID_HOME', 'local.properties']:
            self.assertIn(text, errors.getvalue())
        self.assertNotIn('Traceback', errors.getvalue())

    def test_malformed_pin_has_clear_error(self):
        errors = io.StringIO()
        with redirect_stderr(errors), self.assertRaises(SystemExit) as failure:
            verifier.main(self.args + ['--expected-cert-sha256', 'bad'])
        self.assertEqual(failure.exception.code, 2)
        self.assertIn('64 位十六进制', errors.getvalue())
        self.assertNotIn('Traceback', errors.getvalue())


if __name__ == '__main__':
    unittest.main()
