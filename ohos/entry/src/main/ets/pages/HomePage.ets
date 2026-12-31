import { PageHeader } from '../components/PageHeader';
import { StatusCard } from '../components/StatusCard';
import { TokenCard } from '../components/TokenCard';
import { ConfigurationOverview } from '../components/ConfigurationOverview';
import { RegistrationForm } from '../components/RegistrationForm';
import { ManagementLoginForm } from '../components/ManagementLoginForm';
import { CoreUiState } from '../model/CoreUiState';
import { LoginRequest, RegisterRequest } from '../model/ManagementModels';

@Component
export struct HomePage {
  @Consume private themeColor: string;
  @Consume private themeSoftColor: string;
  @ObjectLink state: CoreUiState;
  @Prop @Watch('onManagementAuthenticatedChanged') managementAuthenticated: boolean = false;
  @State private showManagementAccount: boolean = false;
  @State private registrationMode: boolean = false;
  scrollController: Scroller = new Scroller();
  onOpenSettings: () => void = (): void => {};
  onSaveToken: () => void = (): void => {};
  onLoginManagementAccount: (request: LoginRequest, rememberCredentials: boolean) => Promise<void> =
    async (_request: LoginRequest, _rememberCredentials: boolean): Promise<void> => {
      throw new Error('管理账号登录失败');
    };
  onRegisterManagementAccount: (request: RegisterRequest) => Promise<boolean> =
    async (_request: RegisterRequest): Promise<boolean> => { throw new Error('注册失败，请稍后重试'); };

  private onManagementAuthenticatedChanged(): void {
    if (this.managementAuthenticated) {
      this.showManagementAccount = false;
    }
  }

  @Builder
  private managementAccountSheet() {
    if (this.registrationMode) {
      RegistrationForm({
        onRegister: (request: RegisterRequest): Promise<boolean> => this.onRegisterManagementAccount(request),
        onReturnToLogin: (): void => { this.registrationMode = false; }
      })
    } else {
      ManagementLoginForm({
        onLogin: (request: LoginRequest, rememberCredentials: boolean): Promise<void> =>
          this.onLoginManagementAccount(request, rememberCredentials),
        onOpenRegistration: (): void => { this.registrationMode = true; }
      })
    }
  }

  build() {
    Scroll(this.scrollController) {
      GridRow({
        columns: { xs: 4, sm: 8, md: 12, lg: 12, xl: 12 },
        breakpoints: { value: ['600vp', '840vp', '1200vp', '1600vp'], reference: BreakpointsReference.WindowSize }
      }) {
        GridCol({
          span: { xs: 4, sm: 8, md: 10, lg: 10, xl: 8 },
          offset: { xs: 0, sm: 0, md: 1, lg: 1, xl: 2 }
        }) {
          Column({ space: 18 }) {
            Row({ space: 12 }) {
              Row() {
                PageHeader({ title: 'OpenP2P', subtitle: '安全、轻量的点对点连接' })
              }
              .layoutWeight(1)

              Button() {
                SymbolGlyph($r('sys.symbol.gearshape_fill'))
                  .fontSize(22)
                  .fontColor([$r('app.color.text_primary')])
              }
              .width(44)
              .height(44)
              .type(ButtonType.Circle)
              .backgroundColor($r('app.color.card_background'))
              .shadow({ radius: 10, color: $r('app.color.card_shadow'), offsetX: 0, offsetY: 4 })
              .accessibilityText('设置')
              .onClick((): void => {
                this.onOpenSettings();
              })
            }
            .width('100%')
            .alignItems(VerticalAlign.Top)

            GridRow({
              columns: { xs: 1, sm: 1, md: 2, lg: 2, xl: 2 },
              gutter: { x: 18, y: 18 },
              breakpoints: {
                value: ['600vp', '840vp', '1200vp', '1600vp'],
                reference: BreakpointsReference.WindowSize
              }
            }) {
              GridCol({ span: 1 }) {
                StatusCard({ state: this.state })
              }
              GridCol({ span: 1 }) {
                ConfigurationOverview({ state: this.state,
                  managementAuthenticated: this.managementAuthenticated })
              }
              if (!this.managementAuthenticated) {
                GridCol({ span: { xs: 1, sm: 1, md: 2, lg: 2, xl: 2 } }) {
                  TokenCard({ state: this.state, onSave: this.onSaveToken })
                }
                GridCol({ span: { xs: 1, sm: 1, md: 2, lg: 2, xl: 2 } }) {
                  Button('登录管理账号')
                    .width('100%').height(48).fontColor(this.themeColor)
                    .backgroundColor(this.themeSoftColor).borderRadius(14)
                    .onClick((): void => {
                      this.registrationMode = false;
                      this.showManagementAccount = true;
                    })
                }
              }
            }
            .width('100%')
          }
          .width('100%')
          .justifyContent(FlexAlign.Start)
          .alignItems(HorizontalAlign.Start)
          .padding({ left: 20, right: 20, top: 24, bottom: 128 })
        }
      }
      .width('100%')
    }
    .width('100%')
    .height('100%')
    .align(Alignment.Top)
    .backgroundColor($r('app.color.page_background'))
    .bindSheet($$this.showManagementAccount, this.managementAccountSheet(), {
      height: SheetSize.LARGE,
      dragBar: true,
      preferType: SheetType.BOTTOM,
      keyboardAvoidMode: SheetKeyboardAvoidMode.TRANSLATE_AND_RESIZE,
      title: { title: this.registrationMode ? '新用户注册' : '管理账号' }
    })
  }
}
