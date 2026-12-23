import { LoginRequest, ManagementCredentials, ManagementUserProfile, RegisterRequest } from '../model/ManagementModels';
import { ManagementApiService } from './ManagementApiService';
import { ManagementCredentialStore } from './ManagementCredentialStore';

export interface ManagementSignIn {
  token: string;
  profile: ManagementUserProfile;
}

export class ManagementSession {
  private static instance: ManagementSession = new ManagementSession();
  readonly api: ManagementApiService = new ManagementApiService();
  private store: ManagementCredentialStore = new ManagementCredentialStore();

  static getInstance(): ManagementSession {
    return ManagementSession.instance;
  }

  async restore(): Promise<ManagementSignIn | undefined> {
    try {
      await this.store.removeLegacyCredentials();
    } catch (_) {
      // Never read legacy passwords; try removal again on the next launch.
    }
    const token = await this.store.loadToken();
    return token.length > 0 ? this.loadSignIn(token) : undefined;
  }

  async login(request: LoginRequest): Promise<ManagementSignIn> {
    return this.loadSignIn(await this.api.login(request));
  }

  async register(request: RegisterRequest): Promise<ManagementSignIn | undefined> {
    const token = await this.api.register(request);
    if (token.length === 0) {
      return undefined;
    }
    try {
      return await this.loadSignIn(token);
    } catch (_) {
      // Signup succeeded. An unavailable profile should lead to sign-in, not another signup.
      return undefined;
    }
  }

  saveToken(token: string): Promise<void> {
    return this.store.saveToken(token);
  }

  loadSavedCredentials(): Promise<ManagementCredentials | undefined> {
    return this.store.loadSavedCredentials();
  }

  async updateSavedCredentials(credentials: ManagementCredentials | null): Promise<void> {
    try {
      if (credentials) {
        await this.store.saveSavedCredentials(credentials);
      } else {
        await this.store.clearSavedCredentials();
      }
    } catch (_) {
      throw new Error(credentials ? '无法保存账号和密码，请稍后重试' : '无法清除已保存的账号和密码，请稍后重试');
    }
  }

  private async loadSignIn(token: string): Promise<ManagementSignIn> {
    const profile = await this.api.getUserProfile(token);
    return { token: token, profile: profile };
  }
}
