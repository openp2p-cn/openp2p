import {
  isRegistrationEmailValid, isRegistrationRateLimited, ManagementRequestError, managementRegistrationErrorMessage,
  REGISTRATION_EMAIL_CODE_REJECTED, registrationEmailCodeError
} from '../model/ManagementAuth';
import { RegisterRequest } from '../model/ManagementModels';
import { ManagementSession } from '../service/ManagementSession';
import { ManagementCaptchaField, ManagementCaptchaState } from './ManagementCaptchaField';

const EMAIL_RESEND_SECONDS = 60;

@Component
export struct RegistrationForm {
  @Consume private themeColor: string;
  @State private username: string = '';
  @State private password: string = '';
  @State private passwordConfirmation: string = '';
  @State private phone: string = '';
  @State private email: string = '';
  @State private emailCode: string = '';
  @State private codeSentEmail: string = '';
  @State private sendingEmailCode: boolean = false;
  @State private resendSeconds: number = 0;
  @State private emailMessage: string = '';
  @State private captcha: ManagementCaptchaState = new ManagementCaptchaState();
  @State private agreed: boolean = false;
  @State private registering: boolean = false;
  @State private registered: boolean = false;
  @State private message: string = '';
  onRegister: (request: RegisterRequest) => Promise<boolean> = async (_request: RegisterRequest): Promise<boolean> => {
    throw new Error('注册失败，请稍后重试');
  };
  onReturnToLogin: () => void = (): void => {};
  private closed: boolean = false;
  private resendTimer: number = -1;
  private resendAt: number = 0;

  aboutToAppear(): void {
    this.captcha.refresh();
  }

  aboutToDisappear(): void {
    this.closed = true;
    this.captcha.invalidate();
    this.stopResendTimer();
  }

  private stopResendTimer(): void {
    if (this.resendTimer >= 0) {
      clearInterval(this.resendTimer);
      this.resendTimer = -1;
    }
  }

  private startResendTimer(): void {
    this.stopResendTimer();
    this.resendAt = Date.now() + EMAIL_RESEND_SECONDS * 1000;
    this.resendSeconds = EMAIL_RESEND_SECONDS;
    this.resendTimer = setInterval((): void => {
      this.resendSeconds = Math.max(0, Math.ceil((this.resendAt - Date.now()) / 1000));
      if (this.resendSeconds === 0) {
        this.stopResendTimer();
      }
    }, 1000);
  }

  private emailEdited(value: string): void {
    if (value.trim() !== this.email.trim()) {
      this.codeSentEmail = '';
      this.emailCode = '';
      this.emailMessage = '';
      this.message = '';
    }
    this.email = value;
  }

  private async sendEmailCode(): Promise<void> {
    if (this.closed || this.sendingEmailCode || this.registering || this.registered || Date.now() < this.resendAt) {
      return;
    }
    const email = this.email.trim();
    if (!isRegistrationEmailValid(email)) {
      this.emailMessage = '请输入有效的邮箱地址';
      return;
    }
    this.emailMessage = '';
    this.sendingEmailCode = true;
    try {
      await ManagementSession.getInstance().api.sendRegistrationEmailCode(email);
      if (this.closed) {
        return;
      }
      this.startResendTimer();
      if (email === this.email.trim()) {
        this.codeSentEmail = email;
        this.emailCode = '';
        this.emailMessage = '验证码已发送，请查收邮件';
      } else {
        this.emailMessage = '邮箱已修改，请为当前邮箱重新获取验证码';
      }
    } catch (error) {
      if (this.closed) {
        return;
      }
      if (isRegistrationRateLimited(error)) {
        this.startResendTimer();
      }
      if (email === this.email.trim()) {
        this.emailMessage = this.registrationErrorMessage(error, '发送邮箱验证码失败，请稍后重试');
      }
    } finally {
      if (!this.closed) {
        this.sendingEmailCode = false;
      }
    }
  }

  private registrationErrorMessage(error: Object, fallback: string): string {
    if (error instanceof ManagementRequestError) {
      return managementRegistrationErrorMessage(error, fallback);
    }
    return error instanceof Error ? error.message : fallback;
  }

  private async submit(): Promise<void> {
    if (this.closed || this.registering || this.registered || this.sendingEmailCode) {
      return;
    }
    const username = this.username.trim();
    if (username.length < 8 || this.password.length < 8) {
      this.message = '用户名和密码不能少于 8 个字符';
      return;
    }
    if (this.password !== this.passwordConfirmation) {
      this.message = '两次输入密码不一致，请重新输入';
      return;
    }
    const email = this.email.trim();
    const emailCode = this.emailCode.trim();
    const emailError = registrationEmailCodeError(email, this.codeSentEmail, emailCode);
    if (emailError.length > 0) {
      this.message = emailError;
      return;
    }
    const captchaId = this.captcha.challenge.id;
    const captchaCode = this.captcha.code.trim();
    if (this.captcha.loading || captchaId.length === 0 || captchaCode.length === 0) {
      this.message = '请获取并填写图片验证码';
      return;
    }
    if (!this.agreed) {
      this.message = '请先阅读并同意用户协议和隐私协议';
      return;
    }
    const request: RegisterRequest = {
      user: username, password: this.password, phone: this.phone.trim(), email: email,
      emailCode: emailCode, captchaId: captchaId, captchaCode: captchaCode
    };
    this.registering = true;
    this.message = '';
    try {
      const authenticated = await this.onRegister(request);
      if (!this.closed) {
        this.registered = true;
        this.password = '';
        this.passwordConfirmation = '';
        this.emailCode = '';
        this.captcha.clear();
        this.stopResendTimer();
        this.message = authenticated ? '注册成功，已自动登录' : '账号已创建，未能自动登录。请返回登录。';
      }
    } catch (error) {
      if (!this.closed) {
        this.message = this.registrationErrorMessage(error, '注册失败，请稍后重试');
        if (error instanceof ManagementRequestError && error.businessCode === REGISTRATION_EMAIL_CODE_REJECTED) {
          this.emailCode = '';
        }
        this.captcha.refresh();
      }
    } finally {
      if (!this.closed) {
        this.registering = false;
      }
    }
  }

  build() {
    Scroll() {
      Column({ space: 14 }) {
        if (!this.registered) {
          Column({ space: 6 }) {
            Text('用户名').fontSize(14).fontColor($r('app.color.text_secondary'))
            TextInput({ text: this.username, placeholder: '至少 8 个字符' })
              .accessibilityText('用户名').contentType(ContentType.USER_NAME).enabled(!this.registering)
              .height(52).fontSize(16).backgroundColor($r('app.color.page_background')).borderRadius(14)
              .onChange((value: string): void => { this.username = value; this.message = ''; })
          }.width('100%').alignItems(HorizontalAlign.Start)
          Column({ space: 6 }) {
            Text('密码').fontSize(14).fontColor($r('app.color.text_secondary'))
            TextInput({ text: this.password, placeholder: '至少 8 个字符' })
              .accessibilityText('密码').type(InputType.Password).contentType(ContentType.NEW_PASSWORD)
              .height(52).fontSize(16).backgroundColor($r('app.color.page_background')).borderRadius(14)
              .enabled(!this.registering)
              .onChange((value: string): void => { this.password = value; this.message = ''; })
          }.width('100%').alignItems(HorizontalAlign.Start)
          Column({ space: 6 }) {
            Text('确认密码').fontSize(14).fontColor($r('app.color.text_secondary'))
            TextInput({ text: this.passwordConfirmation, placeholder: '再次输入密码' })
              .accessibilityText('确认密码').type(InputType.Password).enabled(!this.registering)
              .height(52).fontSize(16).backgroundColor($r('app.color.page_background')).borderRadius(14)
              .onChange((value: string): void => { this.passwordConfirmation = value; this.message = ''; })
          }.width('100%').alignItems(HorizontalAlign.Start)
          Column({ space: 6 }) {
            Text('手机号（选填）').fontSize(14).fontColor($r('app.color.text_secondary'))
            TextInput({ text: this.phone, placeholder: '请输入手机号' })
              .accessibilityText('手机号，选填').type(InputType.PhoneNumber).enabled(!this.registering)
              .height(52).fontSize(16).backgroundColor($r('app.color.page_background')).borderRadius(14)
              .onChange((value: string): void => { this.phone = value; this.message = ''; })
          }.width('100%').alignItems(HorizontalAlign.Start)
          Column({ space: 6 }) {
            Text('邮箱（必填）').fontSize(14).fontColor($r('app.color.text_secondary'))
            TextInput({ text: this.email, placeholder: '用于注册和找回密码' })
              .accessibilityText('邮箱，必填').type(InputType.Email).enabled(!this.registering)
              .height(52).fontSize(16).backgroundColor($r('app.color.page_background')).borderRadius(14)
              .onChange((value: string): void => { this.emailEdited(value); })
          }.width('100%').alignItems(HorizontalAlign.Start)
          Column({ space: 6 }) {
            Text('邮箱验证码').fontSize(14).fontColor($r('app.color.text_secondary'))
            Row({ space: 8 }) {
              TextInput({ text: this.emailCode, placeholder: '6 位数字' })
                .accessibilityText('邮箱验证码，6 位数字').type(InputType.Number).maxLength(6)
                .height(52).fontSize(16).backgroundColor($r('app.color.page_background')).borderRadius(14)
                .layoutWeight(1).enabled(!this.registering && !this.sendingEmailCode && this.codeSentEmail.length > 0)
                .onChange((value: string): void => {
                  this.emailCode = value;
                  if (value.length > 0) {
                    this.message = '';
                  }
                })
              Button(this.sendingEmailCode ? '发送中…' : (this.resendSeconds > 0 ?
                `${this.resendSeconds} 秒后重发` : '获取验证码'))
                .height(48).fontSize(14)
                .accessibilityDescription('用于获取邮箱验证码')
                .enabled(!this.sendingEmailCode && !this.registering && this.resendSeconds === 0)
                .onClick((): void => { this.sendEmailCode(); })
            }.width('100%')
            if (this.emailMessage.length > 0) {
              Text(this.emailMessage).width('100%').fontSize(14).fontColor($r('app.color.text_secondary'))
            }
          }.width('100%').alignItems(HorizontalAlign.Start)
          ManagementCaptchaField({
            state: this.captcha,
            disabled: this.registering,
            onCodeEdited: (): void => { this.message = ''; }
          })
          Row({ space: 8 }) {
            Toggle({ type: ToggleType.Checkbox, isOn: this.agreed })
              .accessibilityText('同意用户协议和隐私协议').selectedColor(this.themeColor).enabled(!this.registering)
              .onChange((value: boolean): void => { this.agreed = value; this.message = ''; })
            Text('我已阅读并同意').fontSize(14).fontColor($r('app.color.text_secondary'))
            Hyperlink('https://console.openpxp.com/agreement', '用户协议').color(this.themeColor)
            Text('和').fontSize(14).fontColor($r('app.color.text_secondary'))
            Hyperlink(
              'https://agreement-drcn.hispace.dbankcloud.cn/index.html?lang=zh&agreementId=2013507738654513472',
              '隐私协议'
            ).color(this.themeColor)
          }.width('100%').alignItems(VerticalAlign.Center)
          if (this.message.length > 0) {
            Text(this.message).width('100%').fontSize(14).fontColor($r('app.color.status_failed'))
          }
          Button(this.registering ? '正在注册…' : '注册并登录')
            .width('100%').height(48).enabled(!this.registering && !this.sendingEmailCode)
            .onClick((): void => { this.submit(); })
        } else {
          Text(this.message).width('100%').fontSize(16).fontColor($r('app.color.text_primary'))
        }
        Button('返回登录')
          .width('100%').height(48).fontColor(this.themeColor).backgroundColor(Color.Transparent)
          .enabled(!this.registering).onClick((): void => { this.onReturnToLogin(); })
      }
      .width('100%').constraintSize({ maxWidth: 640 })
      .padding({ left: 20, right: 20, top: 12, bottom: 32 })
    }
    .width('100%').height('100%').align(Alignment.Top)
  }
}
