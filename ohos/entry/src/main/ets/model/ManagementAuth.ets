import { ManagementCredentials } from './ManagementModels';

const CAPTCHA_REJECTED = 565;
const REGISTRATION_RATE_LIMITED = 567;
export const REGISTRATION_EMAIL_CODE_REJECTED = 562;
export const MANAGEMENT_SESSION_EXPIRED = '登录凭证无效，请重新登录';

export class ManagementRequestError extends Error {
  readonly status: number;
  readonly businessCode: number;

  constructor(status: number, businessCode: number, message: string) {
    super(message);
    this.status = status;
    this.businessCode = businessCode;
  }
}

export function managementLoginErrorMessage(status: number, businessCode: number): string {
  if (businessCode === CAPTCHA_REJECTED) {
    return '验证码错误或已过期，请重新输入';
  }
  if (status === 401) {
    return '管理账号或密码错误';
  }
  if (status === 429) {
    return '请求过于频繁，请稍后再试';
  }
  if (status >= 500) {
    return '管理服务暂不可用，请稍后重试';
  }
  return '登录失败，请检查账号和密码后重试';
}

export function isRegistrationEmailValid(email: string): boolean {
  return /^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email);
}

export function registrationEmailCodeError(email: string, sentEmail: string, code: string): string {
  if (!isRegistrationEmailValid(email)) {
    return '请输入有效的邮箱地址';
  }
  if (email !== sentEmail) {
    return '请先为当前邮箱获取验证码';
  }
  return /^[0-9]{6}$/.test(code) ? '' : '请输入 6 位邮箱验证码';
}

export function isRegistrationRateLimited(error: Object): boolean {
  return error instanceof ManagementRequestError &&
    (error.status === 429 || error.businessCode === REGISTRATION_RATE_LIMITED);
}

export function managementRegistrationErrorMessage(error: ManagementRequestError, fallback: string): string {
  if (isRegistrationRateLimited(error)) {
    return '请求过于频繁，请稍后再试';
  }
  switch (error.businessCode) {
    case 560:
      return '该用户名已被注册';
    case 561:
      return '该邮箱或手机号已被注册';
    case REGISTRATION_EMAIL_CODE_REJECTED:
      return '邮箱验证码错误或已过期，请重新输入';
    case 563:
      return '用户名和密码不能少于 8 个字符';
    case 564:
      return '邮箱格式不正确';
    case CAPTCHA_REJECTED:
      return '图片验证码错误或已过期，请重新输入';
    default:
      return error.status >= 500 ? '管理服务暂不可用，请稍后重试' : fallback;
  }
}

export function parseSavedManagementCredentials(value: string): ManagementCredentials | undefined {
  if (value.length === 0) {
    return undefined;
  }
  try {
    const saved = JSON.parse(value) as ManagementCredentials;
    if (!saved || typeof saved.username !== 'string' || typeof saved.password !== 'string' ||
      saved.username.trim().length === 0 || saved.password.length === 0) {
      return undefined;
    }
    return { username: saved.username.trim(), password: saved.password };
  } catch (_) {
    return undefined;
  }
}

export function isManagementSessionExpired(error: Object): boolean {
  return error instanceof ManagementRequestError && error.status === 401;
}
