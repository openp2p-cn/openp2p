import { http } from '@kit.NetworkKit';
import { MANAGEMENT_SESSION_EXPIRED, ManagementRequestError, managementLoginErrorMessage } from '../model/ManagementAuth';
import {
  ApiResult,
  DeviceEditRequest,
  DeviceListResponse,
  LoginRequest,
  ManagementAuthResponse,
  ManagementCaptcha,
  ManagementUserProfile,
  MemberStatusResponse,
  MappingDeleteRequest,
  MappingEditRequest,
  MappingSwitchRequest,
  PortMapping,
  PortMappingResponse,
  RemoteCheckResponse,
  RemoteCheckRequest,
  RegisterRequest,
  SdwanConfig,
  UserProfileResponse
} from '../model/ManagementModels';

const SERVER_HOST = 'https://console.openpxp.com';
const REQUEST_TIMEOUT = 10000;
const CAPTCHA_IMAGE_PREFIX = 'data:image/png;base64,';
const MAX_CAPTCHA_IMAGE_LENGTH = 64 * 1024;

export class ManagementApiService {
  private token: string = '';
  private tokenRevision: number = 0;
  onSessionExpired?: () => void;

  setToken(token: string): void {
    this.token = token;
    this.tokenRevision++;
  }

  async getCaptcha(): Promise<ManagementCaptcha> {
    const captcha = await this.request<ManagementCaptcha>(`/api/v2/captcha?_t=${Date.now()}`,
      http.RequestMethod.GET, undefined, false);
    if (typeof captcha.id !== 'string' || captcha.id.trim().length === 0 ||
      typeof captcha.image !== 'string' || !captcha.image.startsWith(CAPTCHA_IMAGE_PREFIX) ||
      captcha.image.length <= CAPTCHA_IMAGE_PREFIX.length || captcha.image.length > MAX_CAPTCHA_IMAGE_LENGTH) {
      throw new Error('验证码图片格式错误，请换一张');
    }
    return captcha;
  }

  async login(request: LoginRequest): Promise<string> {
    try {
      const response = await this.request<ManagementAuthResponse>('/api/v2/user/login',
        http.RequestMethod.POST, request, false);
      if ((response.error !== 0 && response.error !== '0') ||
        typeof response.token !== 'string' || response.token.trim().length === 0) {
        throw new Error('登录响应无效，请稍后重试');
      }
      return response.token;
    } catch (error) {
      if (error instanceof ManagementRequestError) {
        throw new Error(managementLoginErrorMessage(error.status, error.businessCode));
      }
      throw new Error(this.errorMessage(error));
    }
  }

  async sendRegistrationEmailCode(email: string): Promise<void> {
    const response = await this.request<ManagementAuthResponse>(
      `/api/v2/user/registercode?email=${encodeURIComponent(email)}`, http.RequestMethod.GET, undefined, false);
    if (response.error !== 0 && response.error !== '0') {
      throw new Error('发送邮箱验证码失败，请稍后重试');
    }
  }

  async register(request: RegisterRequest): Promise<string> {
    const response = await this.request<ManagementAuthResponse>('/api/v2/user/signup',
      http.RequestMethod.POST, request, false);
    if (response.error !== 0 && response.error !== '0') {
      throw new Error('注册失败，请稍后重试');
    }
    return typeof response.token === 'string' ? response.token.trim() : '';
  }

  async getUserProfile(managementToken: string): Promise<ManagementUserProfile> {
    const response = await this.request<UserProfileResponse>('/api/v1/user/profile', http.RequestMethod.POST,
      undefined, true, true, managementToken);
    const profile = response.profile;
    const token = typeof profile?.token === 'string' ? profile.token.trim() : '';
    if (!profile || !/^\d+$/.test(token) || /^0+$/.test(token)) {
      throw new Error('无法从用户信息获取 OpenP2P Token');
    }
    return profile;
  }

  async getDevices(): Promise<DeviceListResponse> {
    return this.request<DeviceListResponse>('/api/v1/devices', http.RequestMethod.GET);
  }

  async getSdwan(): Promise<SdwanConfig> {
    const config = await this.request<SdwanConfig>('/api/v1/sdwans/', http.RequestMethod.GET);
    config.Nodes = config.Nodes ? config.Nodes : [];
    config.centralNode = config.centralNode ? config.centralNode : '';
    config.gateway = config.gateway ? config.gateway : '10.0.0.0/24';
    config.mode = config.mode ? config.mode : 'fullmesh';
    config.forceRelay = config.forceRelay ? config.forceRelay : 0;
    config.punchPriority = config.punchPriority ? config.punchPriority : 0;
    return config;
  }

  async editDevice(name: string, request: DeviceEditRequest): Promise<ApiResult> {
    return this.request<ApiResult>(`/api/v1/device/${encodeURIComponent(name)}/edit`, http.RequestMethod.POST, request);
  }

  async deleteDevice(name: string): Promise<ApiResult> {
    return this.request<ApiResult>(`/api/v1/device/${encodeURIComponent(name)}/delete`, http.RequestMethod.GET);
  }

  async updateDevice(name: string, edgeServer: string): Promise<ApiResult> {
    return this.push<ApiResult>(name, 6, 0, edgeServer);
  }

  async restartDevice(name: string, edgeServer: string): Promise<ApiResult> {
    return this.push<ApiResult>(name, 11, 0, edgeServer);
  }

  async getMappings(name: string, edgeServer: string): Promise<PortMapping[]> {
    const response = await this.push<PortMappingResponse>(name, 7, 1, edgeServer);
    return response.Apps ? response.Apps.filter((item: PortMapping): boolean => item.srcPort > 0) : [];
  }

  async saveMapping(name: string, peerEdgeServer: string, request: MappingEditRequest): Promise<ApiResult> {
    const path = `/api/v1/device/${encodeURIComponent(name)}/push?subtype=9&edgeserver=${encodeURIComponent(peerEdgeServer)}`;
    return this.request<ApiResult>(path, http.RequestMethod.POST, request);
  }

  async deleteMapping(name: string, edgeServer: string, mapping: PortMapping): Promise<ApiResult> {
    const request: MappingDeleteRequest = {
      appName: mapping.appName,
      protocol0: mapping.protocol,
      srcPort0: mapping.srcPort,
      peerNode: mapping.peerNode,
      dstHost: mapping.dstHost,
      dstPort: mapping.dstPort
    };
    return this.push<ApiResult>(name, 9, 0, edgeServer, request);
  }

  async switchMapping(name: string, mapping: PortMapping, enabled: number): Promise<ApiResult> {
    const body: MappingSwitchRequest = {
      appName: mapping.appName,
      peerNode: mapping.peerNode,
      protocol: mapping.protocol,
      srcPort: mapping.srcPort,
      enabled: enabled
    };
    return this.request<ApiResult>(`/api/v1/device/${encodeURIComponent(name)}/switchapp`,
      http.RequestMethod.POST, body);
  }

  async checkRemote(peerNode: string, edgeServer: string, host: string, port: number): Promise<RemoteCheckResponse> {
    const body: RemoteCheckRequest = { host: host, port: port };
    return this.push<RemoteCheckResponse>(peerNode, 19, 1, edgeServer, body, false);
  }

  async saveSdwan(config: SdwanConfig): Promise<ApiResult> {
    return this.request<ApiResult>('/api/v1/sdwan/edit', http.RequestMethod.POST, config);
  }

  async refreshSdwanNode(name: string, edgeServer: string): Promise<ApiResult> {
    return this.push<ApiResult>(name, 22, 0, edgeServer);
  }

  async getMemberStatus(name: string, edgeServer: string): Promise<MemberStatusResponse> {
    return this.push<MemberStatusResponse>(name, 17, 1, edgeServer);
  }

  private async push<T>(name: string, subtype: number, rsp: number, edgeServer: string,
    body?: Object, checkBusinessError: boolean = true): Promise<T> {
    const path = `/api/v1/device/${encodeURIComponent(name)}/push?subtype=${subtype}&rsp=${rsp}` +
      `&edgeserver=${encodeURIComponent(edgeServer)}`;
    return this.request<T>(path, http.RequestMethod.POST, body, true, checkBusinessError);
  }

  private async request<T>(path: string, method: http.RequestMethod, body?: Object,
    authenticated: boolean = true, checkBusinessError: boolean = true, managementToken?: string): Promise<T> {
    const headers: Record<string, string> = {
      'Content-Type': 'application/json'
    };
    const tokenRevision = this.tokenRevision;
    if (authenticated) {
      const token = managementToken ?? this.token;
      if (token.length === 0) {
        throw new Error('管理账号未登录');
      }
      headers.Authorization = token;
    }
    const options: http.HttpRequestOptions = {
      method: method,
      header: headers,
      expectDataType: http.HttpDataType.STRING,
      usingCache: false,
      connectTimeout: REQUEST_TIMEOUT,
      readTimeout: REQUEST_TIMEOUT
    };
    if (body !== undefined) {
      options.extraData = JSON.stringify(body);
    }
    const request = http.createHttp();
    try {
      let response: http.HttpResponse;
      try {
        response = await request.request(`${SERVER_HOST}${path}`, options);
      } catch (_) {
        throw new Error('无法连接管理服务，请检查网络后重试');
      }
      const status = response.responseCode;
      const ok = status >= 200 && status < 300;
      const parsed = this.parseResponse(response.result, ok);
      const businessError = parsed['error'];
      let businessErrorCode = 0;
      if (typeof businessError === 'number') {
        businessErrorCode = businessError;
      } else if (typeof businessError === 'boolean') {
        businessErrorCode = businessError ? 1 : 0;
      } else if (typeof businessError === 'string' && businessError.length > 0) {
        const parsedCode = Number(businessError);
        businessErrorCode = Number.isNaN(parsedCode) ? 1 : parsedCode;
      }
      if (!ok) {
        if (authenticated && status === 401) {
          if (managementToken === undefined && tokenRevision === this.tokenRevision) {
            this.onSessionExpired?.();
          }
          throw new ManagementRequestError(status, businessErrorCode, MANAGEMENT_SESSION_EXPIRED);
        }
        throw new ManagementRequestError(status, businessErrorCode, `管理服务请求失败 (${status})`);
      }
      if (checkBusinessError && businessErrorCode !== 0) {
        const detailValue = parsed['message'] ? parsed['message'] : parsed['msg'];
        const detail = typeof detailValue === 'string' && detailValue.length > 0 ? `: ${detailValue}` : '';
        throw new ManagementRequestError(status, businessErrorCode, `管理服务操作失败 (${businessErrorCode})${detail}`);
      }
      if (!checkBusinessError) {
        parsed['error'] = businessErrorCode;
      }
      return parsed as T;
    } finally {
      request.destroy();
    }
  }

  private parseResponse(result: string | Object | ArrayBuffer, ok: boolean): Record<string, Object> {
    if (result === '') {
      return {};
    }
    try {
      if (typeof result === 'string') {
        const parsed = JSON.parse(result) as Record<string, Object>;
        if (parsed && typeof parsed === 'object' && !Array.isArray(parsed)) {
          return parsed;
        }
      }
    } catch (_) {
    }
    if (ok) {
      throw new Error('管理服务响应格式错误，请稍后重试');
    }
    return {};
  }

  private errorMessage(error: Object): string {
    const value = error as Record<string, Object>;
    const message = value['message'];
    return typeof message === 'string' && message.length > 0 ? message : String(error);
  }
}
