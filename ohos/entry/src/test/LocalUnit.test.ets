import { describe, beforeAll, beforeEach, afterEach, afterAll, it, expect } from '@ohos/hypium';
import { punchPriorityOptionIndex, punchPriorityOptionValue } from '../main/ets/model/PunchPriority';
import {
  isManagementSessionExpired, isRegistrationRateLimited, ManagementRequestError, managementLoginErrorMessage,
  managementRegistrationErrorMessage, parseSavedManagementCredentials, registrationEmailCodeError
} from '../main/ets/model/ManagementAuth';

import { coreStartTimeForState } from '../main/ets/service/CoreStatusStore';

export default function localUnitTest() {
  describe('localUnitTest', () => {
    // Defines a test suite. Two parameters are supported: test suite name and test suite function.
    beforeAll(() => {
      // Presets an action, which is performed only once before all test cases of the test suite start.
      // This API supports only one parameter: preset action function.
    });
    beforeEach(() => {
      // Presets an action, which is performed before each unit test case starts.
      // The number of execution times is the same as the number of test cases defined by **it**.
      // This API supports only one parameter: preset action function.
    });
    afterEach(() => {
      // Presets a clear action, which is performed after each unit test case ends.
      // The number of execution times is the same as the number of test cases defined by **it**.
      // This API supports only one parameter: clear action function.
    });
    afterAll(() => {
      // Presets a clear action, which is performed after all test cases of the test suite end.
      // This API supports only one parameter: clear action function.
    });
    it('assertContain', 0, () => {
      // Defines a test case. This API supports three parameters: test case name, filter parameter, and test case function.
      let a = 'abc';
      let b = 'b';
      // Defines a variety of assertion methods, which are used to declare expected boolean conditions.
      expect(a).assertContain(b);
      expect(a).assertEqual(a);
    });
    it('coreRuntimeSurvivesVpnChangesAndRecovery', 0, () => {
      expect(coreStartTimeForState('core_starting', 0, 1000)).assertEqual(0);
      expect(coreStartTimeForState('core_started', 0, 1000)).assertEqual(1000);
      const states: string[] = ['core_started', 'vpn_requested', 'vpn_starting', 'vpn_waiting_config',
        'vpn_ready', 'vpn_recovering', 'core_restarting'];
      states.forEach((state: string): void => {
        expect(coreStartTimeForState(state, 1000, 9000)).assertEqual(1000);
      });
      const stoppedStates: string[] = ['stopped', 'failed', 'recovery_exhausted', 'not_started'];
      stoppedStates.forEach((state: string): void => {
        expect(coreStartTimeForState(state, 1000, 9000)).assertEqual(0);
      });
      expect(coreStartTimeForState('core_started', 0, 10000)).assertEqual(10000);
    });
    it('managementLoginReportsCaptchaErrorsOnSuccessAndFailureStatuses', 0, () => {
      const captchaMessage = '验证码错误或已过期，请重新输入';
      expect(managementLoginErrorMessage(200, 565)).assertEqual(captchaMessage);
      expect(managementLoginErrorMessage(400, 565)).assertEqual(captchaMessage);
      expect(managementLoginErrorMessage(401, 565)).assertEqual(captchaMessage);
      expect(managementLoginErrorMessage(401, 0)).assertEqual('管理账号或密码错误');
      expect(managementLoginErrorMessage(429, 0)).assertEqual('请求过于频繁，请稍后再试');
      expect(managementLoginErrorMessage(503, 0)).assertEqual('管理服务暂不可用，请稍后重试');
    });
    it('managementTokenIsDiscardedOnlyForUnauthorizedResponses', 0, () => {
      expect(isManagementSessionExpired(new ManagementRequestError(401, 0, 'unauthorized'))).assertTrue();
      expect(isManagementSessionExpired(new ManagementRequestError(403, 0, 'forbidden'))).assertFalse();
      expect(isManagementSessionExpired(new ManagementRequestError(503, 0, 'service unavailable'))).assertFalse();
      expect(isManagementSessionExpired(new Error('network offline'))).assertFalse();
    });
    it('registrationEmailCodeMustMatchTheCurrentEmail', 0, () => {
      expect(registrationEmailCodeError('invalid', '', '')).assertEqual('请输入有效的邮箱地址');
      expect(registrationEmailCodeError('next@example.invalid', 'old@example.invalid', '012345'))
        .assertEqual('请先为当前邮箱获取验证码');
      expect(registrationEmailCodeError('old@example.invalid', 'old@example.invalid', '12345'))
        .assertEqual('请输入 6 位邮箱验证码');
      expect(registrationEmailCodeError('old@example.invalid', 'old@example.invalid', '012345')).assertEqual('');
    });
    it('registrationDistinguishesBothCodesAndThrottling', 0, () => {
      const fallback = '注册失败';
      expect(managementRegistrationErrorMessage(new ManagementRequestError(200, 562, ''), fallback))
        .assertEqual('邮箱验证码错误或已过期，请重新输入');
      expect(managementRegistrationErrorMessage(new ManagementRequestError(400, 565, ''), fallback))
        .assertEqual('图片验证码错误或已过期，请重新输入');
      expect(managementRegistrationErrorMessage(new ManagementRequestError(409, 561, ''), fallback))
        .assertEqual('该邮箱或手机号已被注册');
      expect(isRegistrationRateLimited(new ManagementRequestError(429, 0, ''))).assertTrue();
      expect(isRegistrationRateLimited(new ManagementRequestError(200, 567, ''))).assertTrue();
      expect(isRegistrationRateLimited(new ManagementRequestError(503, 0, ''))).assertFalse();
    });
    it('savedCredentialsRequireNonEmptyUsernameAndPassword', 0, () => {
      expect(parseSavedManagementCredentials('')).assertEqual(undefined);
      expect(parseSavedManagementCredentials('{')).assertEqual(undefined);
      expect(parseSavedManagementCredentials('{"username":"","password":"secret"}')).assertEqual(undefined);
      expect(parseSavedManagementCredentials('{"username":"user","password":""}')).assertEqual(undefined);
      const saved = parseSavedManagementCredentials('{"username":" user ","password":"secret"}');
      expect(saved?.username).assertEqual('user');
      expect(saved?.password).assertEqual('secret');
    });
    it('punchPriorityUsesProtocolValues', 0, () => {
      expect(punchPriorityOptionValue(0)).assertEqual(1);
      expect(punchPriorityOptionValue(1)).assertEqual(0);
      expect(punchPriorityOptionValue(2)).assertEqual(2);
      expect(punchPriorityOptionValue(3)).assertEqual(4);
      expect(punchPriorityOptionIndex(0)).assertEqual(1);
      expect(punchPriorityOptionIndex(1)).assertEqual(0);
      expect(punchPriorityOptionIndex(2)).assertEqual(2);
      expect(punchPriorityOptionIndex(4)).assertEqual(3);
      expect(punchPriorityOptionIndex(3)).assertEqual(2);
    });
  });
}
