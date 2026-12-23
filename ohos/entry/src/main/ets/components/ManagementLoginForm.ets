import { LoginRequest } from '../model/ManagementModels';
import { ManagementSession } from '../service/ManagementSession';
import { ManagementCaptchaField, ManagementCaptchaState } from './ManagementCaptchaField';

@Component
export struct ManagementLoginForm {
  @Consume private themeColor: string;
  @State private username: string = '';
  @State private password: string = '';
  @State private saveCredentials: boolean = false;
  @State private loadingCredentials: boolean = true;
  @State private captcha: ManagementCaptchaState = new ManagementCaptchaState();
  @State private submitting: boolean = false;
  @State private loginMessage: string = '';
  onLogin: (request: LoginRequest, rememberCredentials: boolean) => Promise<void> =
    async (_request: LoginRequest, _rememberCredentials: boolean): Promise<void> => {
      throw new Error('管理账号登录失败');
    };
  onOpenRegistration: () => void = (): void => {};
  private closed: boolean = false;
  private loadRevision: number = 0;

  aboutToAppear(): void {
    this.closed = false;
    this.username = '';
    this.password = '';
    this.saveCredentials = false;
    this.loginMessage = '';
    this.loadingCredentials = true;
    this.loadSavedCredentials();
    this.captcha.refresh();
  }

  aboutToDisappear(): void {
    this.closed = true;
    this.loadRevision++;
    this.captcha.invalidate();
  }

  private async loadSavedCredentials(): Promise<void> {
    const revision = ++this.loadRevision;
    try {
      const saved = await ManagementSession.getInstance().loadSavedCredentials();
      if (this.closed || revision !== this.loadRevision || !saved) {
        return;
      }
      if (this.username.length === 0 && this.password.length === 0) {
        this.username = saved.username;
        this.password = saved.password;
        this.saveCredentials = true;
      }
    } catch (_) {
    } finally {
      if (!this.closed && revision === this.loadRevision) {
        this.loadingCredentials = false;
      }
    }
  }

  private async submit(): Promise<void> {
    if (this.submitting || this.loadingCredentials || this.captcha.loading ||
      this.captcha.challenge.id.length === 0) {
      return;
    }
    const user = this.username.trim();
    const captchaCode = this.captcha.code.trim();
    if (user.length === 0 || this.password.length === 0) {
      this.loginMessage = '请填写管理账号和密码';
      return;
    }
    if (captchaCode.length === 0) {
      this.loginMessage = '请输入图片验证码';
      return;
    }
    const request: LoginRequest = {
      user: user,
      password: this.password,
      captchaId: this.captcha.challenge.id,
      captchaCode: captchaCode
    };
    this.submitting = true;
    this.loginMessage = '';
    try {
      await this.onLogin(request, this.saveCredentials);
    } catch (error) {
      if (!this.closed) {
        this.submitting = false;
        this.loginMessage = error instanceof Error ? error.message : '登录失败，请稍后重试';
        this.captcha.refresh();
      }
      return;
    }
    if (!this.closed) {
      this.password = '';
      this.captcha.clear();
      this.submitting = false;
    }
  }

  build() {
    Scroll() {
      Column({ space: 14 }) {
        Column({ space: 6 }) {
          Text('管理账号').fontSize(14).fontColor($r('app.color.text_secondary'))
          TextInput({ text: this.username, placeholder: '请输入管理账号' })
            .accessibilityText('管理账号')
            .contentType(ContentType.USER_NAME)
            .height(52).fontSize(16).backgroundColor($r('app.color.page_background')).borderRadius(14)
            .enabled(!this.submitting)
            .onChange((value: string): void => { this.username = value; this.loginMessage = ''; })
        }.width('100%').alignItems(HorizontalAlign.Start)

        Column({ space: 6 }) {
          Text('密码').fontSize(14).fontColor($r('app.color.text_secondary'))
          TextInput({ text: this.password, placeholder: '请输入管理密码' })
            .accessibilityText('管理密码')
            .type(InputType.Password).contentType(ContentType.PASSWORD)
            .height(52).fontSize(16).backgroundColor($r('app.color.page_background')).borderRadius(14)
            .enabled(!this.submitting)
            .onChange((value: string): void => { this.password = value; this.loginMessage = ''; })
        }.width('100%').alignItems(HorizontalAlign.Start)

        Row({ space: 8 }) {
          Toggle({ type: ToggleType.Checkbox, isOn: this.saveCredentials })
            .selectedColor(this.themeColor)
            .enabled(!this.submitting && !this.loadingCredentials)
            .accessibilityText('保存账号和密码')
            .onChange((value: boolean): void => { this.saveCredentials = value; })
          Column({ space: 2 }) {
            Text('保存账号和密码').fontSize(14).fontColor($r('app.color.text_primary'))
            Text('下次登录只需输入验证码').fontSize(12).fontColor($r('app.color.text_secondary'))
          }.alignItems(HorizontalAlign.Start)
        }
        .width('100%').alignItems(VerticalAlign.Center)

        ManagementCaptchaField({
          state: this.captcha,
          disabled: this.submitting,
          onCodeEdited: (): void => { this.loginMessage = ''; }
        })

        if (this.loginMessage.length > 0) {
          Text(this.loginMessage).width('100%').fontSize(14).fontColor($r('app.color.status_failed'))
        }
        Button(this.submitting ? '正在登录…' : '登录')
          .width('100%').height(48).enabled(!this.submitting && !this.loadingCredentials &&
            this.captcha.challenge.id.length > 0)
          .onClick((): void => { this.submit(); })
        Button('注册新用户')
          .width('100%').height(48).fontColor(this.themeColor).backgroundColor(Color.Transparent)
          .enabled(!this.submitting).onClick((): void => { this.onOpenRegistration(); })
      }
      .width('100%').constraintSize({ maxWidth: 640 })
      .padding({ left: 20, right: 20, top: 12, bottom: 32 })
    }
    .width('100%').height('100%').align(Alignment.Top)
  }
}
